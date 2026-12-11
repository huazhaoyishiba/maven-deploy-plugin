package com.mcp.deploy.settings;

import com.intellij.openapi.components.*;
import com.intellij.util.xmlb.XmlSerializerUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 全局设置的数据格式，也用来读取旧版本按项目保存的配置。
 */
@State(
    name = "MavenDeploySettings",
    storages = @Storage("maven-deploy-plugin.xml")
)
public final class MavenDeploySettings implements PersistentStateComponent<MavenDeploySettings> {

    // ========== 全局设置 ==========
    /** 全局连接超时（秒） */
    public int connectTimeout = 10;
    /** 是否总开关（控制整个插件） */
    public boolean pluginEnabled = true;
    /** 全局配置已被编辑或已从旧项目导入，包括用户清空了服务器列表的情况。 */
    public boolean initialized;

    // ========== 服务器配置列表 ==========
    public List<ServerConfig> servers = new ArrayList<>();

    // ========== 内部类：单条服务器配置 ==========

    public static class ServerConfig {
        /** 唯一标识，用于编辑/删除 */
        public String id = "";
        /** 配置名称，用于列表展示 */
        public String name = "";
        /** SSH 主机 */
        public String host = "";
        /** SSH 端口 */
        public int port = 22;
        /** SSH 用户名 */
        public String user = "root";
        /** SSH 密码（为空则用密钥） */
        public String password = "";
        /** 凭据已转入 PasswordSafe。旧 XML 的 password/keyPassphrase 仅用于迁移。 */
        public boolean credentialsInSafe;
        /** 用户在测试连接时确认的 SSH 主机密钥 SHA-256 指纹。 */
        public String hostKeyFingerprint = "";
        /** SSH 私钥路径 */
        public String privateKeyPath = "";
        /** 私钥 passphrase */
        public String keyPassphrase = "";
        /** 远程上传目录 */
        public String remoteDir = "/opt/app/";
        /**
         * 远端保存的文件名（可自定义/重命名）。
         * 留空 = 沿用本地 jar 文件名；支持 ${jar} / ${name} / ${version} 占位符。
         */
        public String remoteFileName = "";
        /** 上传后执行的远程命令（可选） */
        public String remoteCommand = "";
        /** 是否启用自动上传 */
        public boolean autoUpload = true;

        public ServerConfig() {
            this(UUID.randomUUID().toString());
        }

        public ServerConfig(String id) {
            this.id = id;
        }

        /** 深拷贝 */
        public ServerConfig copy() {
            ServerConfig c = new ServerConfig(this.id);
            c.name = this.name;
            c.host = this.host;
            c.port = this.port;
            c.user = this.user;
            c.password = this.password;
            c.credentialsInSafe = this.credentialsInSafe;
            c.hostKeyFingerprint = this.hostKeyFingerprint;
            c.privateKeyPath = this.privateKeyPath;
            c.keyPassphrase = this.keyPassphrase;
            c.remoteDir = this.remoteDir;
            c.remoteFileName = this.remoteFileName;
            c.remoteCommand = this.remoteCommand;
            c.autoUpload = this.autoUpload;
            return c;
        }

        boolean hasSameFormValues(ServerConfig other) {
            return port == other.port
                && Objects.equals(hostKeyFingerprint, other.hostKeyFingerprint)
                && Objects.equals(name, other.name)
                && Objects.equals(host, other.host)
                && Objects.equals(user, other.user)
                && Objects.equals(password, other.password)
                && Objects.equals(privateKeyPath, other.privateKeyPath)
                && Objects.equals(keyPassphrase, other.keyPassphrase)
                && Objects.equals(remoteDir, other.remoteDir)
                && Objects.equals(remoteFileName, other.remoteFileName)
                && Objects.equals(remoteCommand, other.remoteCommand);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ServerConfig)) return false;
            return Objects.equals(id, ((ServerConfig) o).id);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id);
        }

        public String getDisplayLabel() {
            if (name != null && !name.isEmpty()) return name;
            return user + "@" + host + ":" + port;
        }
    }

    // ========== 兼容旧配置（从单配置迁移） ==========

    // 旧字段，用于序列化兼容
    @Deprecated public String sshHost = "";
    @Deprecated public int sshPort = 22;
    @Deprecated public String sshUser = "root";
    @Deprecated public String sshPassword = "";
    @Deprecated public String sshPrivateKeyPath = "";
    @Deprecated public String sshKeyPassphrase = "";
    @Deprecated public String remoteDir = "/opt/app/";
    @Deprecated public String remoteCommand = "";
    @Deprecated public boolean enabled = true;

    /**
     * 从旧单配置迁移到新列表配置。
     */
    public void migrateIfNeeded() {
        if (servers.isEmpty() && !sshHost.isEmpty()) {
            ServerConfig c = new ServerConfig();
            c.name = "默认服务器";
            c.host = sshHost;
            c.port = sshPort;
            c.user = sshUser;
            c.password = sshPassword;
            c.privateKeyPath = sshPrivateKeyPath;
            c.keyPassphrase = sshKeyPassphrase;
            c.remoteDir = remoteDir;
            c.remoteCommand = remoteCommand;
            c.autoUpload = enabled;
            servers.add(c);

            // 清空旧字段
            sshHost = "";
            sshPort = 22;
            sshUser = "root";
            sshPassword = "";
            sshPrivateKeyPath = "";
            sshKeyPassphrase = "";
            remoteDir = "/opt/app/";
            remoteCommand = "";
            enabled = true;
        }
    }

    MavenDeploySettings copy() {
        MavenDeploySettings copy = new MavenDeploySettings();
        copy.connectTimeout = connectTimeout;
        copy.pluginEnabled = pluginEnabled;
        copy.initialized = initialized;
        for (ServerConfig server : servers) {
            copy.servers.add(server.copy());
        }
        return copy;
    }

    @Nullable
    @Override
    public synchronized MavenDeploySettings getState() {
        MavenDeploySettings saved = copy();
        for (ServerConfig server : saved.servers) {
            if (server.credentialsInSafe) {
                server.password = "";
                server.keyPassphrase = "";
            }
        }
        return saved;
    }

    @Override
    public synchronized void loadState(@NotNull MavenDeploySettings state) {
        XmlSerializerUtil.copyBean(state, this);
        migrateIfNeeded();
    }

}
