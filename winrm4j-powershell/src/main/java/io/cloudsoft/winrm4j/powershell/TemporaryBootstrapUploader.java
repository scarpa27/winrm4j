package io.cloudsoft.winrm4j.powershell;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import io.cloudsoft.winrm4j.client.WinRmShell;

/** Deploys the bundled bridge through a one-shot command and returns its cleanup lease. */
final class TemporaryBootstrapUploader {

    private static final String RESOURCE = "/io/cloudsoft/winrm4j/powershell/bridge/winrm4j-bridge-v1.ps1";
    private static final String PATH_MARKER = "WINRM4J_BOOTSTRAP_PATH=";

    private TemporaryBootstrapUploader() {
    }

    static TemporaryBootstrapLease upload(WinRmShell shell, TemporaryBootstrap bootstrap) {
        byte[] bridge = bridgeBytes();
        String bridgeBase64 = Base64.getEncoder().encodeToString(bridge);
        String expectedHash = sha256(bridge);
        String filename = "winrm4j-bridge-v1-" + UUID.randomUUID() + ".ps1";
        BootstrapCommandRunner.Result result = BootstrapCommandRunner.execute(shell, bootstrap.executable(),
                uploadScript(filename, bridgeBase64, expectedHash));
        requireSuccess(result, "upload");
        String remotePath = parseRemotePath(result.stdout());
        return new TemporaryBootstrapLease(bootstrap.executable(), remotePath);
    }

    private static byte[] bridgeBytes() {
        try (InputStream stream = TemporaryBootstrapUploader.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new BootstrapDeploymentException("bundled PowerShell bridge resource is missing");
            }
            return stream.readAllBytes();
        } catch (IOException e) {
            throw new BootstrapDeploymentException("could not read bundled PowerShell bridge", e);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static void requireSuccess(BootstrapCommandRunner.Result result, String operation) {
        if (result.exitCode() != null && result.exitCode() != 0) {
            throw new BootstrapDeploymentException("bootstrap " + operation + " command failed with exit code "
                    + result.exitCode() + diagnostic(result.stderr()));
        }
        if (result.stderr().length > 0) {
            throw new BootstrapDeploymentException("bootstrap " + operation + " command wrote to standard error"
                    + diagnostic(result.stderr()));
        }
    }

    private static String parseRemotePath(byte[] stdout) {
        String text = new String(stdout, UTF_8);
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\\R", -1)) {
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        if (lines.size() != 1 || !lines.get(0).startsWith(PATH_MARKER)) {
            throw new BootstrapDeploymentException("bootstrap upload did not return one valid path marker");
        }
        try {
            String path = new String(Base64.getDecoder().decode(lines.get(0).substring(PATH_MARKER.length())), UTF_8);
            if (path.isBlank() || path.indexOf('\r') >= 0 || path.indexOf('\n') >= 0) {
                throw new BootstrapDeploymentException("bootstrap upload returned an invalid remote path");
            }
            return path;
        } catch (IllegalArgumentException e) {
            throw new BootstrapDeploymentException("bootstrap upload returned an invalid path marker", e);
        }
    }

    static String cleanupScript(String remotePath) {
        String encodedPath = Base64.getEncoder().encodeToString(remotePath.getBytes(UTF_8));
        return """
                $ErrorActionPreference = 'Stop'
                $ProgressPreference = 'SilentlyContinue'
                $path = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('%s'))
                if ([System.IO.File]::Exists($path)) {
                    [System.IO.File]::Delete($path)
                }
                $directory = [System.IO.Path]::GetDirectoryName($path)
                if ($null -ne $directory -and [System.IO.Directory]::Exists($directory) -and
                        [System.IO.Directory]::GetFileSystemEntries($directory).Count -eq 0) {
                    [System.IO.Directory]::Delete($directory)
                }
                """.formatted(encodedPath);
    }

    private static String uploadScript(String filename, String bridgeBase64, String expectedHash) {
        return """
                $ErrorActionPreference = 'Stop'
                $ProgressPreference = 'SilentlyContinue'
                $directory = [System.IO.Path]::Combine([System.IO.Path]::GetTempPath(), 'winrm4j-bridge')
                [System.IO.Directory]::CreateDirectory($directory) | Out-Null
                $path = [System.IO.Path]::Combine($directory, '%s')
                $temporaryPath = $path + '.tmp'
                $bytes = [System.Convert]::FromBase64String('%s')
                [System.IO.File]::WriteAllBytes($temporaryPath, $bytes)
                $sha256 = [System.Security.Cryptography.SHA256]::Create()
                try {
                    $actualHash = ([System.BitConverter]::ToString($sha256.ComputeHash([System.IO.File]::ReadAllBytes($temporaryPath)))).Replace('-', '').ToLowerInvariant()
                }
                finally {
                    $sha256.Dispose()
                }
                if (-not [System.StringComparer]::OrdinalIgnoreCase.Equals($actualHash, '%s')) {
                    [System.IO.File]::Delete($temporaryPath)
                    throw 'Bundled bridge SHA-256 verification failed.'
                }
                [System.IO.File]::Move($temporaryPath, $path)
                [System.Console]::Out.WriteLine('%s' + [System.Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($path)))
                """.formatted(filename, bridgeBase64, expectedHash, PATH_MARKER);
    }

    private static String diagnostic(byte[] bytes) {
        String text = new String(bytes, UTF_8).strip();
        return text.isEmpty() ? "" : ": " + text;
    }
}
