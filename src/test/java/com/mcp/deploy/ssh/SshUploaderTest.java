package com.mcp.deploy.ssh;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import com.mcp.deploy.settings.MavenDeploySettings;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SshUploaderTest {
    @Test
    void failedReplacementPreservesLiveJar() {
        ChannelSftp sftp = new ChannelSftp() {
            @Override public SftpATTRS lstat(String path) throws SftpException {
                throw new SftpException(SSH_FX_NO_SUCH_FILE, path);
            }
            @Override public void rename(String oldPath, String newPath) throws SftpException {
                throw new SftpException(SSH_FX_FAILURE, "overwrite unsupported");
            }
            @Override public void rm(String path) { fail("Existing JAR must survive"); }
        };
        assertThrows(SshUploader.DeploymentStopped.class,
            () -> SshUploader.replaceRemoteFile(sftp, "/app/temp", "/app/live.jar", 1000, command -> 1));
        assertNotEquals(SshUploader.temporaryPath("/app"), SshUploader.temporaryPath("/app"));
        assertSame(SshUploader.targetLock("server-key", "/app/live.jar"),
            SshUploader.targetLock("server-key", "/app/live.jar"));
    }

    @Test
    void unreadableTargetCannotBeTreatedAsFirstDeployment() {
        ChannelSftp denied = new ChannelSftp() {
            @Override public SftpATTRS lstat(String path) throws SftpException {
                throw new SftpException(SSH_FX_PERMISSION_DENIED, path);
            }
            @Override public void rename(String oldPath, String newPath) { fail("Live JAR must remain in place"); }
        };
        var error = assertThrows(SshUploader.DeploymentStopped.class, () -> SshUploader.replaceRemoteFile(
            denied, "/app/temp", "/app/live.jar", 1000, command -> fail("No remote command expected")));
        assertTrue(error.getMessage().contains("备份旧 JAR 失败"));
    }

    @Test
    void failedRestartCountsAsFailedAndRunsOnlyOnce() {
        AtomicInteger calls = new AtomicInteger();
        boolean success = SshUploader.upload(null, Path.of("app.jar"), new MavenDeploySettings.ServerConfig(), () -> {
            SshUploader.runAfterUpload("/app/live.jar", "restart", command -> {
                calls.incrementAndGet();
                return 1;
            });
            return "/app/live.jar";
        });
        assertFalse(success);
        assertEquals(1, calls.get());
    }

    @Test
    void lostCommandReplyReportsAlreadyPublished() {
        var failure = assertThrows(SshUploader.DeploymentStopped.class,
            () -> SshUploader.runAfterUpload("/app/live.jar", "restart", command -> { throw new IOException(); }));
        assertTrue(failure.getMessage().contains("JAR 已更新"));
        assertThrows(SshUploader.DeploymentStopped.class,
            () -> SshUploader.runAfterUpload("/app/live.jar", "restart", command -> -1));
    }

    @Test
    void onlyConfirmedKeyIsAcceptedDuringDeployment() {
        byte[] key = {1, 2, 3};
        PinnedHostKey initial = new PinnedHostKey("", null);
        assertNotEquals(HostKeyRepository.OK, initial.check("host", key));
        PinnedHostKey test = new PinnedHostKey("", fp -> fp.startsWith("SHA256:"));
        assertEquals(HostKeyRepository.OK, test.check("host", key));
        PinnedHostKey deploy = new PinnedHostKey(test.fingerprint(), null);
        assertEquals(HostKeyRepository.OK, deploy.check("host", key));
        assertNotEquals(HostKeyRepository.OK, deploy.check("host", new byte[]{2}));
    }
}
