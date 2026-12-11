package com.mcp.deploy.settings;

import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import com.intellij.util.messages.Topic;
import com.mcp.deploy.settings.MavenDeploySettings.ServerConfig;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/** 当前 IDE 实例中所有项目共用的部署配置。 */
@State(
    name = "GlobalMavenDeploySettings",
    storages = @Storage(value = "maven-deploy-plugin.xml", roamingType = RoamingType.DISABLED)
)
public final class GlobalDeploySettings implements PersistentStateComponent<MavenDeploySettings> {

    public static final Topic<Runnable> CHANGED = Topic.create("Maven Deploy settings changed", Runnable.class);

    private static final String GLOBAL = "global";
    private final DeployCredentials credentials;
    private boolean credentialsLoaded;

    public GlobalDeploySettings() {
        this(new DeployCredentials(com.intellij.ide.passwordSafe.PasswordSafe::getInstance));
    }

    GlobalDeploySettings(DeployCredentials credentials) {
        this.credentials = credentials;
    }

    private MavenDeploySettings state = new MavenDeploySettings();

    public static GlobalDeploySettings getInstance(@NotNull Project project) {
        GlobalDeploySettings global = ApplicationManager.getApplication().getService(GlobalDeploySettings.class);
        if (global.prepare(project.getService(MavenDeploySettings.class), project.getLocationHash())) {
            publishChange();
        }
        return global;
    }

    /** PasswordSafe may prompt on the EDT. Keep state snapshots and checkbox changes available during I/O. */
    boolean prepare(MavenDeploySettings legacy, String projectScope) {
        synchronized (credentials) {
            loadGlobalCredentials();
            MavenDeploySettings imported;
            synchronized (legacy) {
                imported = legacy.copy();
            }
            boolean importing;
            synchronized (this) {
                importing = !state.initialized && !imported.servers.isEmpty();
            }
            for (ServerConfig server : imported.servers) {
                if (!server.credentialsInSafe) {
                    credentials.save(projectScope, server);
                    synchronized (legacy) {
                        int index = legacy.servers.indexOf(server);
                        if (index >= 0 && legacy.servers.get(index).hasSameFormValues(server)) {
                            legacy.servers.get(index).credentialsInSafe = true;
                        }
                    }
                } else if (importing) {
                    credentials.load(projectScope, server);
                }
            }
            if (!importing) return false;
            for (ServerConfig server : imported.servers) credentials.save(GLOBAL, server);
            synchronized (this) {
                if (state.initialized) return false;
                imported.initialized = true;
                state = imported;
            }
            return true;
        }
    }

    /** Caller serializes credential operations on credentials. */
    private void loadGlobalCredentials() {
        if (credentialsLoaded) return;
        MavenDeploySettings loaded = snapshot();
        for (ServerConfig server : loaded.servers) {
            if (server.credentialsInSafe) credentials.load(GLOBAL, server);
            else credentials.save(GLOBAL, server);
            synchronized (this) {
                ServerConfig current = state.servers.get(state.servers.indexOf(server));
                current.password = server.password;
                current.keyPassphrase = server.keyPassphrase;
                current.credentialsInSafe = true;
            }
        }
        credentialsLoaded = true;
    }

    public synchronized MavenDeploySettings snapshot() {
        return state.copy();
    }

    @Override
    public synchronized MavenDeploySettings getState() {
        return state.getState();
    }

    @Override
    public void loadState(@NotNull MavenDeploySettings saved) {
        boolean wasLoaded;
        synchronized (credentials) {
            wasLoaded = credentialsLoaded;
            saved.migrateIfNeeded();
            synchronized (this) {
                state = saved.copy();
            }
            credentialsLoaded = false;
        }
        if (wasLoaded) {
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                synchronized (credentials) {
                    loadGlobalCredentials();
                }
                publishChange();
            });
        }
    }

    public void setPluginEnabled(boolean enabled) {
        synchronized (this) {
            state.pluginEnabled = enabled;
            state.initialized = true;
        }
        publishChange();
    }

    /** original 为打开表单时的快照。记录已删除或在其他窗口编辑过时返回 false。 */
    public boolean saveServer(ServerConfig server, @Nullable ServerConfig original) {
        synchronized (credentials) {
            loadGlobalCredentials();
            ServerConfig updated = server.copy();
            ServerConfig current;
            synchronized (this) {
                int index = state.servers.indexOf(server);
                current = index < 0 ? null : state.servers.get(index);
                if (original == null && current != null) return false;
                if (original != null && (current == null || !server.equals(original)
                    || !current.hasSameFormValues(original))) return false;
            }
            if (current == null || !Objects.equals(current.password, updated.password)
                || !Objects.equals(current.keyPassphrase, updated.keyPassphrase)) {
                credentials.save(GLOBAL, updated);
            }
            updated.credentialsInSafe = true;
            synchronized (this) {
                if (current == null) {
                    state.servers.add(updated);
                } else {
                    updated.autoUpload = current.autoUpload;
                    state.servers.set(state.servers.indexOf(current), updated);
                }
                state.initialized = true;
            }
        }
        publishChange();
        return true;
    }

    public void removeServers(List<String> ids) {
        boolean removed = false;
        try {
            synchronized (credentials) {
                for (ServerConfig server : snapshot().servers) {
                    if (!ids.contains(server.id)) continue;
                    credentials.remove(GLOBAL, server);
                    synchronized (this) {
                        state.servers.remove(server);
                        state.initialized = true;
                    }
                    removed = true;
                }
            }
        } finally {
            if (removed) publishChange();
        }
    }

    public void setAutoUpload(String id, boolean enabled) {
        synchronized (this) {
            int index = state.servers.indexOf(new ServerConfig(id));
            if (index < 0) return;
            state.servers.get(index).autoUpload = enabled;
            state.initialized = true;
        }
        publishChange();
    }

    /** 避免在持有状态锁时调用其他项目的 Swing 监听器。 */
    private static void publishChange() {
        Application app = ApplicationManager.getApplication();
        Runnable notify = () -> app.getMessageBus().syncPublisher(CHANGED).run();
        if (app.isDispatchThread()) {
            notify.run();
        } else {
            app.invokeLater(notify);
        }
    }
}
