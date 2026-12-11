package com.mcp.deploy.settings;

import com.intellij.credentialStore.CredentialAttributes;
import com.intellij.credentialStore.CredentialStore;
import com.intellij.credentialStore.Credentials;
import com.intellij.mock.MockApplication;
import com.intellij.mock.MockProject;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.util.Disposer;
import com.intellij.util.xmlb.XmlSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GlobalDeploySettingsTest {
    private final Disposable lifetime = Disposer.newDisposable();
    private MockApplication application;
    private final java.util.Map<CredentialAttributes, String> passwords = new java.util.HashMap<>();
    private final DeployCredentials credentials = new DeployCredentials(() -> new CredentialStore() {
        public Credentials get(CredentialAttributes key) {
            String value = passwords.get(key);
            return value == null ? null : new Credentials(null, value);
        }

        public void set(CredentialAttributes key, Credentials value) {
            if (value == null) passwords.remove(key);
            else passwords.put(key, value.getPasswordAsString());
        }
    });

    @BeforeEach
    void startApplication() {
        application = MockApplication.setUp(lifetime);
    }

    @AfterEach
    void stopApplication() {
        Disposer.dispose(lifetime);
    }

    @Test
    void twoProjectsShareTheSameServiceAndReceiveChanges() throws Exception {
        GlobalDeploySettings shared = new GlobalDeploySettings(credentials);
        application.registerService(GlobalDeploySettings.class, shared);
        MockProject emptyProject = new MockProject(null, lifetime);
        emptyProject.registerService(MavenDeploySettings.class, new MavenDeploySettings());
        MockProject configuredProject = new MockProject(null, lifetime);
        MavenDeploySettings legacy = new MavenDeploySettings();
        legacy.servers.add(new MavenDeploySettings.ServerConfig());
        configuredProject.registerService(MavenDeploySettings.class, legacy);

        AtomicInteger changes = new AtomicInteger();
        application.getMessageBus().connect(lifetime).subscribe(GlobalDeploySettings.CHANGED, changes::incrementAndGet);
        SwingUtilities.invokeAndWait(() -> {
            assertSame(shared, GlobalDeploySettings.getInstance(emptyProject));
            assertTrue(shared.snapshot().servers.isEmpty());
            GlobalDeploySettings fromOldProject = GlobalDeploySettings.getInstance(configuredProject);
            fromOldProject.setPluginEnabled(false);
            fromOldProject.setAutoUpload(legacy.servers.get(0).id, false);
        });
        MavenDeploySettings fromEmptyProject = GlobalDeploySettings.getInstance(emptyProject).snapshot();
        assertFalse(fromEmptyProject.pluginEnabled);
        assertFalse(fromEmptyProject.servers.get(0).autoUpload);
        assertEquals(3, changes.get());
    }

    @Test
    void firstConfiguredProjectSuppliesTheSharedSettings() {
        GlobalDeploySettings shared = new GlobalDeploySettings(credentials);
        assertFalse(shared.prepare(new MavenDeploySettings(), "legacy"));

        MavenDeploySettings legacy = new MavenDeploySettings();
        legacy.sshHost = "example.test";
        legacy.sshPort = 2222;
        legacy.sshPassword = "test-password";
        legacy.remoteDir = "/srv/demo";
        legacy.enabled = false;
        legacy.pluginEnabled = false;
        legacy.connectTimeout = 25;
        MavenDeploySettings oldProject = new MavenDeploySettings();
        oldProject.loadState(legacy);
        assertTrue(shared.prepare(oldProject, "legacy"));
        assertEquals("", oldProject.getState().servers.get(0).password);
        assertEquals("", shared.getState().servers.get(0).password);

        MavenDeploySettings view = shared.snapshot();
        assertFalse(view.pluginEnabled);
        assertEquals(25, view.connectTimeout);
        MavenDeploySettings.ServerConfig server = view.servers.get(0);
        assertEquals("example.test", server.host);
        assertEquals(2222, server.port);
        assertEquals("test-password", server.password);
        assertEquals("/srv/demo", server.remoteDir);
        assertFalse(server.autoUpload);

        server.host = "another.example.test";
        assertEquals("example.test", shared.snapshot().servers.get(0).host);
        assertFalse(shared.prepare(oldProject, "legacy"));
    }

    @Test
    void savedGlobalConfigurationSurvivesRestartAndWinsOverOtherProjects() {
        MavenDeploySettings oldProject = new MavenDeploySettings();
        MavenDeploySettings.ServerConfig server = new MavenDeploySettings.ServerConfig();
        server.remoteFileName = "app.jar";
        server.keyPassphrase = "test-passphrase";
        server.remoteCommand = "echo done";
        oldProject.servers.add(server);

        GlobalDeploySettings initial = new GlobalDeploySettings(credentials);
        assertTrue(initial.prepare(oldProject, "legacy"));
        GlobalDeploySettings restored = new GlobalDeploySettings(credentials);
        var state = initial.getState();
        assertEquals("", state.servers.get(0).keyPassphrase);
        restored.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(state), state.getClass()));

        assertFalse(restored.prepare(oldProject, "legacy"));
        MavenDeploySettings.ServerConfig saved = restored.snapshot().servers.get(0);
        assertEquals(server.id, saved.id);
        assertEquals("app.jar", saved.remoteFileName);
        assertEquals("test-passphrase", saved.keyPassphrase);
        assertEquals("echo done", saved.remoteCommand);
        assertTrue(saved.autoUpload);
    }

    @Test
    void failedLegacyMigrationKeepsOriginalSecretsForRetry() {
        GlobalDeploySettings locked = new GlobalDeploySettings(new DeployCredentials(() -> {
            throw new IllegalStateException("locked");
        }));
        MavenDeploySettings legacy = new MavenDeploySettings();
        MavenDeploySettings.ServerConfig server = new MavenDeploySettings.ServerConfig();
        server.password = "old-secret";
        legacy.servers.add(server);
        assertThrows(IllegalStateException.class, () -> locked.prepare(legacy, "project"));
        assertEquals("old-secret", legacy.getState().servers.get(0).password);
        assertFalse(locked.getState().initialized);
    }

    @Test
    void oldGlobalXmlMigratesAndDeletedCredentialIsRemoved() {
        MavenDeploySettings previous = new MavenDeploySettings();
        MavenDeploySettings.ServerConfig server = new MavenDeploySettings.ServerConfig();
        server.password = "password";
        server.keyPassphrase = "passphrase";
        previous.servers.add(server);
        previous.initialized = true;
        GlobalDeploySettings shared = new GlobalDeploySettings(credentials);
        shared.loadState(previous);
        shared.prepare(new MavenDeploySettings(), "project");
        var saved = shared.getState().servers.get(0);
        assertEquals("", saved.password);
        assertEquals("", saved.keyPassphrase);
        assertEquals(1, passwords.size());
        shared.removeServers(List.of(server.id));
        assertTrue(passwords.isEmpty());
    }

    @Test
    void simultaneousEditsPreserveSwitchesAndDeletionSurvivesRestart() {
        GlobalDeploySettings shared = new GlobalDeploySettings(credentials);
        MavenDeploySettings.ServerConfig original = new MavenDeploySettings.ServerConfig();
        assertTrue(shared.saveServer(original, null));
        MavenDeploySettings.ServerConfig edit = original.copy();
        edit.host = "server.example.test";
        shared.setAutoUpload(edit.id, false);
        assertTrue(shared.saveServer(edit, original));
        assertFalse(shared.snapshot().servers.get(0).autoUpload);
        assertFalse(shared.saveServer(original, original));
        shared.removeServers(List.of(edit.id));
        assertFalse(shared.saveServer(edit, edit));

        GlobalDeploySettings restored = new GlobalDeploySettings(credentials);
        var state = shared.getState();
        restored.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(state), state.getClass()));
        MavenDeploySettings legacy = new MavenDeploySettings();
        legacy.servers.add(original);
        assertFalse(restored.prepare(legacy, "legacy"));
        assertTrue(restored.snapshot().servers.isEmpty());
    }
}
