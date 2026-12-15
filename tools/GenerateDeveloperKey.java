import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;

public final class GenerateDeveloperKey {
    private GenerateDeveloperKey() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("Expected output path");
        }

        Path output = Path.of(args[0]).toAbsolutePath().normalize();
        Files.createDirectories(output.getParent());
        if (Files.exists(output)) {
            throw new IllegalStateException("Refusing to overwrite existing key: " + output);
        }

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(4096);
        KeyPair pair = generator.generateKeyPair();
        Files.write(output, pair.getPrivate().getEncoded());
        System.out.println(output);
    }
}

