package irlquestbook.service;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Store only refresh credentials, scoped to the OS user and Identity Platform project. */
interface SessionVault {
    String read() throws Exception;

    void save(String value) throws Exception;

    void clear() throws Exception;

    static SessionVault open(String project) {
        String system = System.getProperty("os.name");
        if (system.startsWith("Windows")) return new Windows(project);
        if (system.startsWith("Mac")) return new Keychain(project);
        return null;
    }

    /** Pass secrets on stdin so they never appear in process arguments or shell history. */
    private static String execute(String input, String... args) throws Exception {
        Process process =
                new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            try (var stream = process.getOutputStream()) {
                stream.write(input.getBytes(UTF_8));
            }
            if (!process.waitFor(25, TimeUnit.SECONDS) || process.exitValue() != 0)
                throw new IOException("Credential store unavailable");
            return new String(process.getInputStream().readAllBytes(), UTF_8).trim();
        } finally {
            process.destroyForcibly();
        }
    }

    /** Windows DPAPI protects the ciphertext file for the current Windows login. */
    final class Windows implements SessionVault {
        final Path path;

        Windows(String project) {
            path = Path.of(System.getProperty("user.home"), ".irlquestbook", project + ".dpapi");
        }

        private String protect(String operation, String input) throws Exception {
            String script =
                    "$ErrorActionPreference='Stop'; Add-Type -AssemblyName System.Security; "
                            + "$data=[Convert]::FromBase64String([Console]::In.ReadToEnd());"
                            + "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::"
                            + operation
                            + "($data,$null,'CurrentUser'))";
            return execute(
                    input,
                    System.getenv("SystemRoot")
                            + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe",
                    "-NoProfile",
                    "-NonInteractive",
                    "-Command",
                    script);
        }

        public String read() throws Exception {
            return new String(
                    Base64.getDecoder().decode(protect("Unprotect", Files.readString(path))),
                    UTF_8);
        }

        public void save(String value) throws Exception {
            String encrypted =
                    protect("Protect", Base64.getEncoder().encodeToString(value.getBytes(UTF_8)));
            if (encrypted.isBlank()) throw new IOException();
            Files.createDirectories(path.getParent());
            Files.writeString(path, encrypted);
        }

        public void clear() throws IOException {
            Files.deleteIfExists(path);
        }
    }

    /** macOS login Keychain. Encode stdin to avoid command delimiters in interactive mode. */
    final class Keychain implements SessionVault {
        final String service;

        Keychain(String project) {
            service = "irlquestbook." + project;
        }

        public String read() throws Exception {
            return new String(
                    Base64.getDecoder()
                            .decode(
                                    execute(
                                            "",
                                            "/usr/bin/security",
                                            "find-generic-password",
                                            "-a",
                                            "desktop",
                                            "-s",
                                            service,
                                            "-w")),
                    UTF_8);
        }

        public void save(String value) throws Exception {
            execute(
                    "add-generic-password -U -a desktop -s "
                            + service
                            + " -w "
                            + Base64.getEncoder().encodeToString(value.getBytes(UTF_8))
                            + "\n",
                    "/usr/bin/security",
                    "-i");
            if (!read().equals(value)) throw new IOException();
        }

        public void clear() throws Exception {
            Process process =
                    new ProcessBuilder(
                                    "/usr/bin/security",
                                    "delete-generic-password",
                                    "-a",
                                    "desktop",
                                    "-s",
                                    service)
                            .start();
            try {
                if (!process.waitFor(25, TimeUnit.SECONDS)
                        || (process.exitValue() != 0 && process.exitValue() != 44))
                    throw new IOException();
            } finally {
                process.destroyForcibly();
            }
        }
    }
}
