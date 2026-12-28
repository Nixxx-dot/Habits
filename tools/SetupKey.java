import java.nio.file.*;
import java.util.Base64;

// Run once locally with JDK 17. No network, command-line passwords or repository files.
class SetupKey {
    public static void main(String[] args) throws Exception {
        Path folder = Path.of(System.getProperty("user.home"), "4LIFE-private");
        Path key = folder.resolve("4life.p12");
        Path copy = folder.resolve("FOURLIFE_KEYSTORE.txt");
        Files.createDirectories(folder);
        if (Files.exists(key) || Files.exists(copy)) {
            System.err.println("Already exists, nothing changed: " + folder);
            System.exit(1);
        }
        String exe = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
        String tool = Path.of(System.getProperty("java.home"),"bin",exe).toString();
        System.out.println("Choose a unique, long password (ASCII). Save it as FOURLIFE_PASSWORD.");
        int code = new ProcessBuilder(tool,"-genkeypair","-alias","fourlife","-keyalg","RSA",
            "-keysize","3072","-validity","12000","-storetype","PKCS12","-keystore",key.toString(),
            "-dname","CN=4LIFE").inheritIO().start().waitFor();
        if (code != 0) System.exit(code);
        Files.writeString(copy,Base64.getEncoder().encodeToString(Files.readAllBytes(key)),StandardOpenOption.CREATE_NEW);
        System.out.println("Copy private text into FOURLIFE_KEYSTORE: " + copy);
        System.out.println("Keep a secure backup of " + key + " and your password. Never commit either file.");
    }
}
