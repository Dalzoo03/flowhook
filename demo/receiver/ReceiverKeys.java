import dev.flowhook.signing.WebhookSignature;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ReceiverKeys {
    private final WebhookSignature legacy;
    private final Map<String,WebhookSignature> keys;

    ReceiverKeys(WebhookSignature legacy,Map<String,WebhookSignature> keys) {
        this.legacy=java.util.Objects.requireNonNull(legacy);
        for(String id:keys.keySet()) {
            if(!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("Canonical key ID required");
        }
        this.keys=Map.copyOf(keys);
    }

    WebhookSignature select(List<String> ids) {
        if(ids==null) return legacy;
        return ids.size()==1 ? keys.get(ids.getFirst()) : null;
    }

    static ReceiverKeys load(WebhookSignature legacy,Path directory) throws IOException {
        if(directory==null) return new ReceiverKeys(legacy,Map.of());
        var keys=new HashMap<String,WebhookSignature>();
        try(var files=Files.list(directory)) {
            for(Path file:files.toList()) {
                String name=file.getFileName().toString();
                if(!name.endsWith(".key")) throw new IOException();
                String id=name.substring(0,name.length()-4);
                if(!UUID.fromString(id).toString().equals(id) || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new IOException();
                if(Files.getFileStore(file).supportsFileAttributeView("posix")) {
                    var permissions=Files.getPosixFilePermissions(file,LinkOption.NOFOLLOW_LINKS);
                    if(!permissions.equals(PosixFilePermissions.fromString("rw-------"))
                            && !permissions.equals(PosixFilePermissions.fromString("r--------"))) throw new IOException();
                }
                try(var input=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
                    byte[] encoded=input.readNBytes(129);
                    if(encoded.length>128) throw new IOException();
                    byte[] key=Base64.getDecoder().decode(new String(encoded,java.nio.charset.StandardCharsets.US_ASCII).strip());
                    try {
                        keys.put(id,new WebhookSignature(key,Clock.systemUTC()));
                    } finally { java.util.Arrays.fill(key,(byte)0); }
                }
            }
            return new ReceiverKeys(legacy,keys);
        } catch(IOException | IllegalArgumentException | SecurityException invalid) {
            throw new IOException("Receiver signing key configuration invalid");
        }
    }
}
