package com.mcp.deploy.ssh;

import com.intellij.openapi.diagnostic.Logger;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;

import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import static com.mcp.deploy.ssh.SshUploader.literalPath;
import static com.mcp.deploy.ssh.SshUploader.shellEscape;

/** 在替换前将旧文件完整复制到同一个远端目录。 */
final class RemoteJarBackup {
    private static final Logger LOG = Logger.getInstance(RemoteJarBackup.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss", Locale.ROOT);

    private RemoteJarBackup() {}

    /** 只有目标路径确实不存在时才返回 null。其他错误都在替换前停止部署。 */
    static String create(ChannelSftp sftp, String live, LocalDateTime time, int timeoutMs,
                         SshUploader.RemoteCommand commands) throws SshUploader.DeploymentStopped {
        try {
            SftpATTRS source = attributesIfPresent(sftp, live);
            if (source == null) return null;
            if (source.isLink()) source = sftp.stat(literalPath(live));
            if (!source.isReg() || (source.getFlags() & SftpATTRS.SSH_FILEXFER_ATTR_SIZE) == 0) {
                throw new IOException("无法确认旧 JAR 是大小已知的普通文件");
            }

            String prefix = live + "." + STAMP.format(time);
            for (int suffix = 0; ; suffix++) {
                String backup = prefix + (suffix == 0 ? "" : "-" + suffix) + ".bak";
                String stagingDir = backup + ".pending";
                if (!reserveName(sftp, backup, stagingDir)) continue;

                String staged = stagingDir + "/previous";
                boolean stagedMayExist = false;
                try {
                    // 前一个发布者可能刚完成备份并释放此名称。
                    if (attributesIfPresent(sftp, backup) != null) continue;
                    sftp.chmod(0700, literalPath(stagingDir));
                    stagedMayExist = true;
                    copy(sftp, live, staged, timeoutMs, commands);
                    SftpATTRS saved = sftp.lstat(literalPath(staged));
                    if (!saved.isReg() || (saved.getFlags() & SftpATTRS.SSH_FILEXFER_ATTR_SIZE) == 0
                        || saved.getSize() != source.getSize()) {
                        throw new IOException("备份大小验证失败，预期 " + source.getSize() + " 字节，实际 " + saved.getSize());
                    }
                    sftp.chmod(source.getPermissions() & 0777, literalPath(staged));
                    publish(sftp, staged, backup, commands);
                    stagedMayExist = false;
                    return backup;
                } finally {
                    cleanUp(sftp, stagingDir, stagedMayExist ? staged : null);
                }
            }
        } catch (SftpException | JSchException | IOException e) {
            throw new SshUploader.DeploymentStopped("备份旧 JAR 失败，已停止替换 " + live + "：" + e.getMessage(), e);
        }
    }

    /** 同名备份正在写入时，后来的部署直接选择下一序号。 */
    private static boolean reserveName(ChannelSftp sftp, String backup, String stagingDir) throws SftpException {
        if (attributesIfPresent(sftp, backup) != null) return false;
        try {
            sftp.mkdir(stagingDir); // JSch 的 mkdir 使用原始路径，不解析通配符。
            return true;
        } catch (SftpException e) {
            if (attributesIfPresent(sftp, stagingDir) != null || attributesIfPresent(sftp, backup) != null) return false;
            throw e;
        }
    }

    private static void cleanUp(ChannelSftp sftp, String stagingDir, String staged) {
        if (staged != null) {
            try {
                sftp.rm(literalPath(staged));
            } catch (SftpException e) {
                if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) LOG.warn("未能清理备份临时文件 " + staged, e);
            }
        }
        try {
            sftp.rmdir(literalPath(stagingDir));
        } catch (SftpException e) {
            LOG.warn("未能清理备份临时目录 " + stagingDir, e);
        }
    }

    private static SftpATTRS attributesIfPresent(ChannelSftp sftp, String path) throws SftpException {
        try {
            return sftp.lstat(literalPath(path));
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return null;
            throw e;
        }
    }

    private static void copy(ChannelSftp sftp, String source, String target, int timeoutMs,
                             SshUploader.RemoteCommand commands) throws IOException, SftpException, JSchException {
        boolean canCopyOnServer;
        try {
            canCopyOnServer = commands.run("command -v cp >/dev/null 2>&1") == 0;
        } catch (JSchException | IOException e) {
            // 受限账号可以只开放 SFTP。这次探测尚未开始写入副本。
            LOG.debug("无法探测远端 cp，使用 SFTP 复制", e);
            canCopyOnServer = false;
        }
        if (canCopyOnServer) {
            int exit = commands.run("cp '" + shellEscape(source) + "' '" + shellEscape(target) + "'");
            if (exit != 0) throw new IOException("远端 cp 退出码 " + exit);
            return;
        }

        // 两个独立的 channel 分别读旧文件、写远端副本，避免交错使用一个 SFTP 请求流。
        ChannelSftp writer = (ChannelSftp) sftp.getSession().openChannel("sftp");
        try {
            writer.connect(timeoutMs);
            try (OutputStream out = writer.put(literalPath(target))) {
                sftp.get(literalPath(source), out);
            }
        } finally {
            writer.disconnect();
        }
    }

    private static void publish(ChannelSftp sftp, String staged, String backup, SshUploader.RemoteCommand commands)
        throws SftpException, JSchException, IOException {
        try {
            sftp.rename(literalPath(staged), literalPath(backup));
        } catch (SftpException e) {
            if (e.id != ChannelSftp.SSH_FX_OP_UNSUPPORTED && e.id != ChannelSftp.SSH_FX_FAILURE) throw e;
            int exit = commands.run("mv -nT -- '" + shellEscape(staged) + "' '" + shellEscape(backup) + "'");
            // GNU mv -n 遇到同名文件时也可能返回 0，此时临时副本还在。
            if (exit != 0 || attributesIfPresent(sftp, staged) != null) {
                throw new IOException("无法安全保存备份 " + backup, e);
            }
        }
    }
}
