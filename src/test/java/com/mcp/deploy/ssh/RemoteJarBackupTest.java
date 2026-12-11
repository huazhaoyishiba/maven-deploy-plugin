package com.mcp.deploy.ssh;

import com.jcraft.jsch.Buffer;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RemoteJarBackupTest {
    private static final String LIVE = "/srv/worker's app.jar";
    private static final LocalDateTime TIME = LocalDateTime.of(2026, 12, 11, 15, 30, 45);
    private final TestSftp sftp = new TestSftp();

    @Test
    void firstDeploymentHasNothingToBackUp() throws Exception {
        assertNull(RemoteJarBackup.create(sftp, LIVE, TIME, 1000, cmd -> fail(cmd)));
        assertTrue(sftp.dirs.isEmpty());
    }

    @Test
    void twoBackupsInOneSecondKeepBothPreviousVersions() throws Exception {
        sftp.files.put(LIVE, "version one");
        String first = RemoteJarBackup.create(sftp, LIVE, TIME, 1000, sftp::command);
        sftp.files.put(LIVE, "version two");
        String second = RemoteJarBackup.create(sftp, LIVE, TIME, 1000, sftp::command);
        assertEquals(LIVE + ".20261211-153045.bak", first);
        assertEquals(LIVE + ".20261211-153045-1.bak", second);
        assertEquals(Map.of(LIVE, "version two", first, "version one", second, "version two"), sftp.files);
        assertTrue(sftp.dirs.isEmpty());
    }

    @Test
    void incompleteCopyStopsReplacementAndCleansOnlyItsStagingFiles() {
        sftp.files.put(LIVE, "previous");
        sftp.files.put("/srv/new.tmp", "replacement");
        sftp.files.put(LIVE + ".older.bak", "old backup");
        var before = Map.copyOf(sftp.files);
        sftp.truncateCopy = true;
        assertThrows(SshUploader.DeploymentStopped.class, () ->
            SshUploader.replaceRemoteFile(sftp, "/srv/new.tmp", LIVE, 1000, sftp::command));
        assertEquals(before, sftp.files);
        assertTrue(sftp.dirs.isEmpty());
    }

    private static final class TestSftp extends ChannelSftp {
        final Map<String, String> files = new HashMap<>();
        final Set<String> dirs = new HashSet<>();
        boolean truncateCopy;

        @Override public SftpATTRS lstat(String path) throws SftpException {
            String data = files.get(path);
            if (data == null && !dirs.contains(path)) throw new SftpException(SSH_FX_NO_SUCH_FILE, path);
            // JSch 仅通过协议解码构造 SftpATTRS。这里使用普通文件或目录的最小 SFTP v3 属性包。
            Buffer packet = new Buffer(16);
            packet.putInt(SftpATTRS.SSH_FILEXFER_ATTR_SIZE | SftpATTRS.SSH_FILEXFER_ATTR_PERMISSIONS);
            packet.putLong(data == null ? 0 : data.length());
            packet.putInt(data == null ? 0040700 : 0100640);
            try {
                var decode = SftpATTRS.class.getDeclaredMethod("getATTR", Buffer.class);
                decode.setAccessible(true);
                return (SftpATTRS) decode.invoke(null, packet);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }

        @Override public void mkdir(String path) throws SftpException {
            if (!dirs.add(path)) throw new SftpException(SSH_FX_FAILURE, "exists");
        }
        @Override public void chmod(int permissions, String path) {}
        @Override public void rename(String from, String to) { files.put(to, files.remove(from)); }
        @Override public void rm(String path) { files.remove(path); }
        @Override public void rmdir(String path) { assertTrue(dirs.remove(path)); }

        int command(String command) {
            if (command.equals("command -v cp >/dev/null 2>&1")) return 0;
            assertEquals(1, dirs.size());
            String staged = dirs.iterator().next() + "/previous";
            assertEquals("cp '/srv/worker'\\''s app.jar' '" + staged.replace("'", "'\\''") + "'", command);
            files.put(staged, truncateCopy ? "" : files.get(LIVE));
            return 0;
        }
    }
}
