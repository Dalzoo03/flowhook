"use strict";

// Secrets stay in the current page only; every server value is rendered as text.
const state = { user: null, projects: [], project: null, view: "deliveries", page: 0, csrf: null, filters: {}, request: 0 };
const app = document.querySelector("#app");
const modal = document.querySelector("#modal");
const modalContent = document.querySelector("#modal-content");
let noticeTimer;
let modalVersion = 0;

function el(tag, text, className) {
  const node = document.createElement(tag);
  if (text !== undefined && text !== null) node.textContent = String(text);
  if (className) node.className = className;
  return node;
}
function button(text, action, className) {
  const node = el("button", text, className);
  node.type = "button";
  node.addEventListener("click", () => run(action));
  return node;
}
function notify(message) {
  clearTimeout(noticeTimer);
  document.querySelector("#notice").textContent = message;
  noticeTimer = setTimeout(() => { document.querySelector("#notice").textContent = ""; }, 6000);
}
function errorText(error) { return error.message || "요청을 처리하지 못했습니다. 다시 시도해 주세요."; }
async function run(action) { try { await action(); } catch (error) { notify(errorText(error)); } }
async function csrf() { state.csrf = await api("/api/auth/csrf"); }
async function api(path, options = {}) {
  const headers = new Headers(options.headers);
  const method = options.method || "GET";
  if (method !== "GET") {
    if (!state.csrf) await csrf();
    headers.set(state.csrf.headerName, state.csrf.token);
  }
  let body = options.body;
  if (body && !(body instanceof URLSearchParams)) {
    headers.set("Content-Type", "application/json");
    body = JSON.stringify(body);
  }
  const response = await fetch(path, { ...options, method, body, headers, credentials: "same-origin" });
  const raw = await response.text();
  let data;
  try { data = raw ? JSON.parse(raw) : null; } catch { data = null; }
  if (!response.ok) {
    if (response.status === 401 && state.user) { state.user = null; state.request++; modal.close(); login(); }
    const message = data?.message || ({401:"아이디 또는 비밀번호를 확인해 주세요.",403:"보안 확인이 만료되었습니다. 새로고침 후 다시 시도해 주세요.",404:"항목을 찾을 수 없거나 접근할 수 없습니다.",409:"다른 작업으로 상태가 변경되었습니다. 최신 상태를 확인해 주세요."}[response.status]) || `요청에 실패했습니다 (HTTP ${response.status}).`;
    const error = new Error(message + (data?.traceId ? ` · 추적 ID: ${data.traceId}` : ""));
    error.status = response.status;
    throw error;
  }
  return data;
}
function projectPath(suffix = "") { return `/api/projects/${encodeURIComponent(state.project)}${suffix}`; }
function time(value) { return value ? new Date(value).toLocaleString("ko-KR") : "—"; }
function json(value) { return JSON.stringify(value, null, 2) ?? "—"; }
function badge(value) {
  const style = ["SUCCEEDED", "SUCCESS", "활성"].includes(value) ? "good" : ["DEAD", "FAILURE", "비활성"].includes(value) ? "bad" : "pending";
  return el("span", value || "—", `pill ${style}`);
}
function field(form, name, label, value = "", type = "text", required = true) {
  const wrap = el("label", label);
  const input = el(type === "textarea" ? "textarea" : "input");
  input.name = name; input.value = value; input.required = required;
  if (type !== "textarea") input.type = type;
  wrap.append(input); form.append(wrap);
  return input;
}
function openModal(title) {
  modalVersion++;
  modalContent.replaceChildren();
  const top = el("div", null, "dialog-top");
  const heading = el("h2", title); heading.id = "modal-title";
  const close = button("×", () => modal.close()); close.setAttribute("aria-label", "닫기");
  top.append(heading, close); modalContent.append(top);
  if (!modal.open) modal.showModal();
  return modalContent;
}
modal.addEventListener("close", () => { modalVersion++; modalContent.replaceChildren(); });
function modalScope() {
  const version = modalVersion, project = state.project, user = state.user;
  return () => modal.open && version === modalVersion && String(project) === String(state.project) && user === state.user;
}
function editForm(title, fields, submitLabel, save) {
  const root = openModal(title), form = el("form", null, "stack");
  fields(form);
  const errorBox = el("div", "", "error"); errorBox.setAttribute("role", "alert");
  const submit = el("button", submitLabel, "primary"); submit.type = "submit";
  form.append(errorBox, submit); root.append(form);
  let submitting = false;
  form.addEventListener("submit", async event => {
    event.preventDefault();
    if (submitting) return;
    submitting = true; submit.disabled = true; errorBox.textContent = "";
    try { await save(Object.fromEntries(new FormData(form))); }
    catch (error) { errorBox.textContent = errorText(error); }
    finally { submitting = false; submit.disabled = false; }
  });
  return root;
}
function login() {
  app.replaceChildren();
  const layout = el("div", null, "login"), story = el("section", null, "login-story");
  story.append(el("div", "FlowHook", "brand"));
  const copy = el("div"); copy.append(el("h1", "전달의 흐름을\n한눈에."), el("p", "이벤트가 도착한 순간부터 마지막 응답까지. 전달 상태를 확인하고, 실패한 흐름을 다시 연결하세요."));
  const flow = el("div", null, "flow-line"); flow.append(el("span", "이벤트 접수"), el("i"), el("span", "전달 시도"), el("i"), el("span", "응답 확인")); copy.append(flow);
  story.append(copy, el("small", "웹훅 운영을 위한 관리 콘솔"));
  const main = el("main", null, "login-main"); main.id = "main";
  const box = el("div", null, "login-box"), form = el("form", null, "stack");
  box.append(el("h2", "관리자 로그인"), el("p", "계정으로 프로젝트를 관리하세요.", "muted"));
  const username = field(form, "username", "아이디", "admin"); username.autocomplete = "username";
  const password = field(form, "password", "비밀번호", "", "password"); password.autocomplete = "current-password";
  const errorBox = el("div", "", "error"); errorBox.setAttribute("role", "alert");
  const submit = el("button", "로그인", "primary"); submit.type = "submit"; form.append(errorBox, submit);
  form.addEventListener("submit", async event => {
    event.preventDefault(); submit.disabled = true; errorBox.textContent = "";
    try {
      await csrf();
      await api("/api/auth/login", {method:"POST", body:new URLSearchParams(new FormData(form))});
      password.value = ""; await csrf(); state.user = await api("/api/auth/me"); await loadProjects();
    } catch (error) { password.value = ""; errorBox.textContent = errorText(error); }
    finally { submit.disabled = false; }
  });
  box.append(form, el("p", "첫 비밀번호는 실행 시 지정한 값 또는 .local/admin-password 파일에서 직접 확인하세요.", "help"));
  main.append(box); layout.append(story, main); app.append(layout);
}
async function loadProjects() {
  state.projects = await api("/api/projects");
  if (!state.projects.some(p => String(p.id) === String(state.project))) state.project = state.projects[0]?.id ?? null;
  shell(); await render();
}
function shell() {
  app.replaceChildren();
  const side = el("aside", null, "sidebar"); side.append(el("div", "FlowHook", "brand"));
  const label = el("label", "프로젝트"), select = el("select"); select.setAttribute("aria-label", "현재 프로젝트");
  if (!state.projects.length) { const option = el("option", "프로젝트 없음"); select.append(option); select.disabled = true; }
  state.projects.forEach(p => { const option = el("option", p.name); option.value = p.id; select.append(option); });
  select.value = state.project ?? "";
  select.addEventListener("change", () => run(async () => { state.project = select.value; state.page = 0; state.filters = {}; await render(); })); label.append(select); side.append(label);
  const nav = el("nav"); nav.setAttribute("aria-label", "주 메뉴");
  for (const [view, name] of [["deliveries","전달 내역"],["events","이벤트"],["endpoints","전달 대상"],["api-keys","API 키"],["projects","프로젝트 관리"]]) {
    const item = button(name, async () => { state.view = view; state.page = 0; state.filters = {}; shell(); await render(); });
    if (state.view === view) item.setAttribute("aria-current", "page"); nav.append(item);
  }
  side.append(nav);
  const footer = el("footer"); footer.append(el("div", state.user.username), button("로그아웃", async () => {
    await api("/api/auth/logout", {method:"POST"}); state.user = null; state.project = null; state.projects = []; state.request++; modal.close(); await csrf(); login();
  })); side.append(footer);
  const workspace = el("div", null, "workspace"), top = el("header", null, "topbar");
  top.append(el("strong", "웹훅 운영 콘솔"), el("span", "FlowHook"));
  const main = el("main"); main.id = "main"; workspace.append(top, main); app.append(side, workspace);
}
function empty(parent, title, description) { const box = el("div", null, "empty"); box.append(el("strong", title), el("div", description)); parent.append(box); }
function table(parent, headings, rows) {
  const wrap = el("div", null, "table-wrap"), tableNode = el("table"), head = el("thead"), header = el("tr");
  headings.forEach(text => { const th = el("th", text); th.scope = "col"; header.append(th); }); head.append(header);
  const body = el("tbody");
  rows.forEach(cells => { const row = el("tr"); cells.forEach(value => { const cell = el("td"); if (value instanceof Node) cell.append(value); else cell.textContent = value ?? "—"; row.append(cell); }); body.append(row); });
  tableNode.append(head, body); wrap.append(tableNode); parent.append(wrap);
}
function projectForm(project) {
  editForm(project ? "프로젝트 이름 변경" : "프로젝트 만들기", form => { field(form, "name", "프로젝트 이름", project?.name); }, project ? "변경 저장" : "프로젝트 만들기", async values => {
    const result = await api(project ? `/api/projects/${project.id}` : "/api/projects", {method:project ? "PATCH" : "POST", body:values});
    if (!project) state.project = result.id;
    modal.close(); await loadProjects(); notify("프로젝트를 저장했습니다.");
  });
}
function endpointForm(endpoint) {
  const path = projectPath("/endpoints");
  editForm(endpoint ? "전달 대상 수정" : "전달 대상 등록", form => {
    field(form, "name", "이름", endpoint?.name);
    field(form, "url", "수신 URL", endpoint?.url, "url");
    field(form, "eventType", "이벤트 유형", endpoint?.eventType).placeholder = "order.created";
    if (endpoint) {
      if (endpoint.signingKeyId) form.append(el("p", `서명키 ID: ${endpoint.signingKeyId}. 수신 서버에 등록을 마친 뒤 활성화하세요.`, "help"));
      const label = el("label", "전달 상태"), select = el("select"); select.name = "active";
      for (const [value, name] of [["true","활성"],["false","비활성"]]) { const option = el("option", name); option.value = value; select.append(option); }
      select.value = String(endpoint.active); label.append(select); form.append(label);
      form.append(el("p", "URL 변경은 이후 생성되는 전달에 적용됩니다. 기존 전달의 URL은 유지됩니다.", "help"));
    }
  }, endpoint ? "변경 저장" : "대상 등록", async values => {
    if (endpoint) values.active = values.active === "true";
    const current = modalScope(), user = state.user, project = state.project;
    const result = await api(endpoint ? `${path}/${endpoint.id}` : path, {method:endpoint ? "PATCH" : "POST", body:values});
    if (!current()) { if (user === state.user && String(project) === String(state.project)) await render(); return; }
    if (result.signingKey) {
      const root = openModal("전달 대상 서명키가 발급되었습니다");
      root.append(el("p", "키 원문은 지금 한 번만 표시됩니다. 수신 서버에 키 ID와 키를 등록한 뒤 대상 수정에서 활성화하세요. 닫은 뒤에는 원문을 다시 조회할 수 없습니다.", "warning"));
      details(root, [["서명키 ID", result.signingKeyId],["대상 상태", "비활성 · 수신 서버 등록 후 활성화"]]);
      root.append(el("pre", result.signingKey, "key"));
      root.append(button("서명키 복사", async () => { await navigator.clipboard.writeText(result.signingKey); notify("서명키를 복사했습니다. 안전한 곳에 보관하세요."); }), button("보관했습니다 · 닫기", () => modal.close(), "primary"));
      await render();
    } else { modal.close(); await render(); notify("전달 대상을 저장했습니다."); }
  });
}
function keyForm() {
  const path = projectPath("/api-keys");
  editForm("API 키 발급", form => { field(form, "name", "키 이름").placeholder = "주문 서비스"; }, "키 발급", async values => {
    const current = modalScope(), user = state.user, project = state.project;
    const result = await api(path, {method:"POST", body:values});
    if (!current()) { if (user === state.user && String(project) === String(state.project)) await render(); return; }
    const root = openModal("API 키가 발급되었습니다");
    root.append(el("p", "이 키는 지금 한 번만 표시됩니다. 안전한 곳에 보관한 뒤 닫으세요.", "warning"));
    root.append(el("pre", result.key, "key"));
    root.append(button("복사", async () => { await navigator.clipboard.writeText(result.key); notify("키를 복사했습니다. 안전한 곳에 보관하세요."); }), button("보관했습니다 · 닫기", () => modal.close(), "primary"));
    await render();
  });
}
function revokeKey(key) {
  const path = projectPath(`/api-keys/${key.id}`);
  const root = openModal("API 키 폐기"); root.append(el("p", `‘${key.name}’ 키를 폐기하면 이 키의 이벤트 접수가 즉시 차단됩니다. 되돌릴 수 없습니다.`));
  root.append(button("취소", () => modal.close()), button("키 폐기", async () => { await api(path, {method:"DELETE"}); modal.close(); await render(); notify("API 키를 폐기했습니다."); }, "danger"));
}
function prepareSigningKeyForm(endpoint) {
  const path = projectPath(`/endpoints/${endpoint.id}/signing-keys`);
  editForm("새 서명키 준비", form => {
    form.append(el("p", "현재 전달과 기존 키는 유지되며 새 후보 키를 발급합니다. 원문은 다음 화면에서 한 번만 표시됩니다.", "help"));
  }, "새 키 준비", async () => {
    const current = modalScope(), user = state.user, project = state.project;
    const result = await api(path, {method:"POST"});
    if (!current()) { if (user === state.user && String(project) === String(state.project)) await render(); return; }
    const root = openModal("새 서명키가 준비되었습니다");
    root.append(el("p", "키 원문은 지금 한 번만 표시됩니다. 수신 서버에 등록·재시작한 뒤 ‘준비 키 전환’을 실행하세요.", "warning"));
    details(root, [["준비 키 ID", result.signingKeyId],["확인 URL", result.expectedUrl]]);
    root.append(el("pre", result.signingKey, "key"));
    root.append(button("서명키 복사", async () => { await navigator.clipboard.writeText(result.signingKey); notify("서명키를 복사했습니다. 안전한 곳에 보관하세요."); }), button("보관했습니다 · 닫기", () => modal.close(), "primary"));
    await render();
  });
}
function activateSigningKeyForm(endpoint) {
  const path = projectPath(`/endpoints/${endpoint.id}/signing-keys/activate`);
  editForm("준비 키 전환", form => {
    details(form, [["현재 키", endpoint.signingKeyId ?? "legacy"],["전환할 준비 키", endpoint.preparedSigningKeyId],["확인 URL", endpoint.url]]);
    const label = el("label", "수신 서버에 새 서명키 등록 및 재시작을 완료했습니다"), box = el("input");
    box.type = "checkbox"; box.name = "receiverReady"; box.required = true; label.prepend(box); form.append(label);
  }, "서명키 전환", async values => {
    if (!values.receiverReady) throw new Error("수신 서버 준비 완료를 확인해 주세요.");
    const current = modalScope(), user = state.user, project = state.project;
    const sameSession = () => user === state.user && String(project) === String(state.project);
    try {
      await api(path, {method:"POST", body:{signingKeyId:endpoint.preparedSigningKeyId, expectedCurrentKeyId:endpoint.signingKeyId ?? null, expectedUrl:endpoint.url, receiverReady:true}});
    } catch (error) { if (sameSession()) await render(); if (current()) throw error; return; }
    if (!current()) { if (sameSession()) await render(); return; }
    modal.close(); await render(); notify("서명키를 전환했습니다.");
  });
}
function filters(panel) {
  const form = el("form", null, "filters");
  const label = el("label", "상태"), select = el("select"); select.name = "status";
  ["", "PENDING", "PROCESSING", "RETRY_WAIT", "SUCCEEDED", "DEAD"].forEach(value => { const option = el("option", value || "전체 상태"); option.value = value; select.append(option); });
  select.value = state.filters.status || ""; label.append(select); form.append(label);
  field(form, "eventId", "이벤트 ID", state.filters.eventId, "text", false);
  const endpoint = field(form, "endpointId", "전달 대상 ID", state.filters.endpointId, "number", false); endpoint.min = "1"; endpoint.step = "1";
  const submit = el("button", "검색"); submit.type = "submit"; form.append(submit);
  form.addEventListener("submit", event => { event.preventDefault(); state.filters = Object.fromEntries(new FormData(form)); state.page = 0; run(render); }); panel.append(form);
}
async function render() {
  const request = ++state.request, main = document.querySelector("#main");
  if (!state.user || !main) return;
  main.replaceChildren();
  const names = {deliveries:["전달 내역","대상별 응답과 재시도 흐름을 확인하세요."],events:["이벤트","접수한 이벤트와 연결된 전달을 확인하세요."],endpoints:["전달 대상","이벤트 유형에 맞는 수신 URL을 관리하세요."],"api-keys":["API 키","프로젝트의 이벤트 접수 권한을 관리하세요."],projects:["프로젝트 관리","서비스별로 전달 대상과 이벤트를 나눠 관리하세요."]};
  const head = el("div", null, "page-head"), intro = el("div"); intro.append(el("h1", names[state.view][0]), el("p", names[state.view][1], "muted")); head.append(intro);
  if (state.view === "projects") head.append(button("프로젝트 만들기", () => projectForm(), "primary"));
  else if (state.project && state.view === "endpoints") head.append(button("대상 등록", () => endpointForm(), "primary"));
  else if (state.project && state.view === "api-keys") head.append(button("키 발급", keyForm, "primary"));
  else if (state.project) head.append(button("새로고침", render));
  main.append(head);
  const panel = el("section", null, "panel"); panel.setAttribute("aria-label", names[state.view][0]); main.append(panel);
  if (state.view === "projects") {
    if (!state.projects.length) empty(panel, "첫 프로젝트를 만들어 보세요", "프로젝트를 만들면 전달 대상과 API 키를 등록할 수 있습니다.");
    else table(panel, ["프로젝트", "ID", "관리"], state.projects.map(p => [p.name, p.id, button("이름 변경", () => projectForm(p))]));
    return;
  }
  if (!state.project) { empty(panel, "프로젝트가 없습니다", "프로젝트 관리에서 첫 프로젝트를 만들어 주세요."); return; }
  if (state.view === "deliveries") filters(panel);
  const loading = el("div", "불러오는 중…", "empty"); loading.setAttribute("role", "status"); panel.append(loading);
  const paged = ["events", "deliveries"].includes(state.view);
  const query = new URLSearchParams({page:String(state.page), size:"20"});
  if (state.view === "deliveries") Object.entries(state.filters).forEach(([key, value]) => { if (value) query.set(key, value.trim()); });
  try {
    const result = await api(projectPath(`/${state.view}`) + (paged ? `?${query}` : ""));
    if (request !== state.request) return;
    loading.remove();
    const rows = paged ? result.content : result;
    if (!rows.length) empty(panel, "아직 표시할 내역이 없습니다", state.view === "deliveries" ? "검색 조건을 바꾸거나 새로운 이벤트를 접수해 보세요." : state.view === "events" ? "API 키로 이벤트를 접수하면 여기에 표시됩니다." : "오른쪽 위 버튼에서 새 항목을 등록하세요.");
    else if (state.view === "endpoints") table(panel, ["이름", "수신 URL", "이벤트 유형", "상태", "서명키", "관리"], rows.map(r => { const actions = el("div"); actions.append(button("수정", () => endpointForm(r)), button("새 키 준비", () => prepareSigningKeyForm(r))); if (r.preparedSigningKeyId) actions.append(button("준비 키 전환", () => activateSigningKeyForm(r))); return [r.name, r.url, r.eventType, badge(r.active ? "활성" : "비활성"), (r.signingKeyId ?? "legacy") + (r.preparedSigningKeyId ? ` (준비: ${r.preparedSigningKeyId})` : ""), actions]; }));
    else if (state.view === "api-keys") table(panel, ["이름", "키 접두사", "발급 시각", "상태", "관리"], rows.map(r => [r.name, r.prefix, time(r.createdAt), badge(r.revokedAt ? "폐기됨" : "활성"), r.revokedAt ? time(r.revokedAt) : button("폐기", () => revokeKey(r), "danger")]));
    else if (state.view === "events") table(panel, ["이벤트 ID", "유형", "전달 수", "접수 시각", "상세"], rows.map(r => [r.eventId, r.type, r.matchedDeliveryCount, time(r.receivedAt), button("원본 보기", () => eventDetail(r.id))]));
    else table(panel, ["전달 ID", "이벤트 ID", "대상 ID", "상태", "HTTP", "시도 / 회차", "상세"], rows.map(r => [r.id, r.eventId, r.endpointId, badge(r.status), r.httpStatus, `${r.attemptCount} / ${r.currentRound}`, button("전달 보기", () => deliveryDetail(r.id))]));
    if (paged) {
      const pager = el("div", null, "pager"), previous = button("이전", async () => { state.page--; await render(); }), next = button("다음", async () => { state.page++; await render(); });
      previous.disabled = state.page === 0; next.disabled = !result.hasNext;
      pager.append(previous, el("span", `${state.page + 1} 페이지`), next); panel.append(pager);
    }
  } catch (error) {
    if (request !== state.request) return;
    loading.remove(); const box = el("div", null, "empty"); box.append(el("p", errorText(error), "error"), button("다시 불러오기", render)); panel.append(box);
  }
}
function details(root, entries) {
  const list = el("dl", null, "details"); entries.forEach(([name,value]) => list.append(el("dt", name), el("dd", value ?? "—"))); root.append(list);
}
function section(root, title, value) { const wrap = el("section", null, "section"); wrap.append(el("h3", title), el("pre", value)); root.append(wrap); }
async function eventDetail(id) {
  const project = state.project, root = openModal("이벤트 상세"); root.append(el("p", "불러오는 중…", "muted"));
  const version = modalVersion;
  try {
    const result = await api(projectPath(`/events/${id}`));
    if (!modal.open || version !== modalVersion || String(project) !== String(state.project)) return;
    const content = openModal("이벤트 상세"); section(content, "이벤트 원본과 대상별 전달", json(result));
  } catch (error) { if (modal.open && version === modalVersion) { root.lastChild.remove(); root.append(el("p", errorText(error), "error")); } }
}
function responseText(base64) {
  if (!base64) return "응답 본문 없음";
  try { return new TextDecoder().decode(Uint8Array.from(atob(base64), ch => ch.charCodeAt(0))); }
  catch { return "응답 바이트를 해석하지 못했습니다."; }
}
async function deliveryDetail(id) {
  const project = state.project, path = projectPath(`/deliveries/${id}`);
  openModal(`전달 #${id}`); modalContent.append(el("p", "불러오는 중…", "muted"));
  const version = modalVersion;
  try {
    const result = await api(path);
    if (!modal.open || version !== modalVersion || String(project) !== String(state.project)) return;
    const root = openModal(`전달 #${id}`), d = result.delivery;
    root.append(badge(d.status));
    details(root, [["이벤트 ID", result.event.eventId],["전달 URL",d.targetUrl],["현재 대상 URL",d.currentEndpointUrl],["대상 상태",d.endpointActive ? "활성" : "비활성"],["결과",d.outcome],["HTTP 상태",d.httpStatus],["응답 시간",d.durationMs == null ? null : `${d.durationMs} ms`],["누적 시도",d.attemptCount],["현재 회차",d.currentRound],["회차 내 시도",d.roundAttemptCount],["다음 시도",time(d.nextAttemptAt)],["처리 기한",time(d.leaseExpiresAt)],["복구 사유",d.recoveryReason],["상태 버전",d.version]]);
    if (d.status === "DEAD") {
      const form = el("form", null, "stack");
      form.append(el("p", "재처리는 기존 URL과 본문으로 새 회차를 시작합니다. 이전 실패와 시도 이력은 유지됩니다.", "warning"));
      const reason = field(form, "reason", "재처리 사유", "", "textarea"); reason.maxLength = 500;
      const errorBox = el("div", "", "error"); errorBox.setAttribute("role", "alert");
      const submit = el("button", "새 회차로 재처리", "primary"); submit.type = "submit"; submit.disabled = !d.endpointActive;
      if (!d.endpointActive) form.append(el("p", "비활성 대상입니다. 전달 대상을 활성화한 뒤 다시 확인하세요.", "help"));
      form.append(errorBox, submit); root.append(form);
      let replayRequest;
      form.addEventListener("submit", async event => {
        event.preventDefault(); submit.disabled = true; reason.disabled = true; errorBox.textContent = "";
        // Reuse the same key/body after an uncertain network result.
        replayRequest ??= {key:crypto.randomUUID(), body:{expectedVersion:d.version, reason:reason.value.trim()}};
        try {
          await api(`${path}/replays`, {method:"POST", headers:{"Idempotency-Key":replayRequest.key}, body:replayRequest.body});
          notify("새 재처리 회차를 시작했습니다."); await render(); await deliveryDetail(id);
        } catch (error) {
          errorBox.textContent = errorText(error);
          if (error.status === 409) {
            errorBox.append(button("최신 전달 상태 불러오기", () => deliveryDetail(id)));
            await render();
          } else submit.disabled = false;
        }
      });
    }
    section(root, "전달 본문", typeof d.payload === "string" ? d.payload : json(d.payload));
    section(root, "접수 이벤트", json(result.event));
    const attempts = el("section", null, "section"); attempts.append(el("h3", "전송 시도 이력")); root.append(attempts);
    if (!result.attempts.length) attempts.append(el("p", "아직 전송 시도가 없습니다.", "muted"));
    for (const attempt of result.attempts) {
      const item = el("details"); item.append(el("summary", `시도 ${attempt.attemptNo} · 회차 ${attempt.roundNo} · ${attempt.outcome || "진행 중"} · HTTP ${attempt.httpStatus ?? "—"}`));
      details(item, [["시작",time(attempt.startedAt)],["종료",time(attempt.finishedAt)],["소요 시간",attempt.durationMs == null ? null : `${attempt.durationMs} ms`],["회차 내 시도",attempt.roundAttemptNo],["복구 사유",attempt.recoveryReason]]);
      section(item, attempt.responseTruncated ? "응답 본문 (일부 생략됨)" : "응답 본문", responseText(attempt.responseBodyBase64)); attempts.append(item);
    }
    section(root, "재처리 요청 이력", result.replays.length ? json(result.replays) : "재처리 요청이 없습니다.");
  } catch (error) { if (modal.open && version === modalVersion) { const root = openModal(`전달 #${id}`); root.append(el("p", errorText(error), "error"), button("다시 불러오기", () => deliveryDetail(id))); } }
}

async function start() {
  app.append(el("div", "FlowHook를 불러오는 중…", "empty"));
  try { await csrf(); state.user = await api("/api/auth/me"); await loadProjects(); }
  catch (error) {
    if (error.status === 401) login();
    else { app.replaceChildren(); const box = el("main"); box.id = "main"; box.append(el("h1", "연결을 확인해 주세요"), el("p", errorText(error), "error"), button("다시 연결", start)); app.append(box); }
  }
}
start();
