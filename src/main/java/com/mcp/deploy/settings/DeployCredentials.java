package com.mcp.deploy.settings;

import com.google.gson.Gson;
import com.intellij.credentialStore.CredentialAttributes;
import com.intellij.credentialStore.CredentialAttributesKt;
import com.intellij.credentialStore.CredentialStore;
import com.mcp.deploy.settings.MavenDeploySettings.ServerConfig;

import java.util.function.Supplier;

/** Store both secrets in a single PasswordSafe password, so an edit cannot save only half a pair. */
final class DeployCredentials {
    private record Secrets(String password, String passphrase) {}
    private static final Gson JSON = new Gson();
    private final Supplier<CredentialStore> store;

    DeployCredentials(Supplier<CredentialStore> store) {
        this.store = store;
    }

    private CredentialAttributes key(String scope, String id) {
        return new CredentialAttributes(CredentialAttributesKt.generateServiceName("Maven Deploy", scope + "/" + id));
    }

    void load(String scope, ServerConfig server) {
        String value = store.get().getPassword(key(scope, server.id));
        Secrets secrets = value == null ? new Secrets("", "") : JSON.fromJson(value, Secrets.class);
        server.password = secrets.password();
        server.keyPassphrase = secrets.passphrase();
    }

    void save(String scope, ServerConfig server) {
        String value = server.password.isEmpty() && server.keyPassphrase.isEmpty() ? null
            : JSON.toJson(new Secrets(server.password, server.keyPassphrase));
        CredentialStore safe = store.get();
        CredentialAttributes key = key(scope, server.id);
        safe.setPassword(key, value);
        if (!java.util.Objects.equals(value, safe.getPassword(key))) {
            throw new IllegalStateException("IDE 凭据库未能保存更改，请检查密码存储设置。");
        }
        server.credentialsInSafe = true;
    }

    void remove(String scope, ServerConfig server) {
        store.get().set(key(scope, server.id), null);
    }
}
