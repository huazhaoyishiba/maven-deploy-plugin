package com.mcp.deploy.ssh;

import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.UserInfo;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.function.Predicate;

/** A per-session verifier. Only a connection test can supply an interactive confirmation. */
final class PinnedHostKey implements HostKeyRepository {
    private String trusted;
    private final Predicate<String> confirm;
    private boolean rejected;

    PinnedHostKey(String trusted, Predicate<String> confirm) {
        this.trusted = trusted;
        this.confirm = confirm;
    }

    @Override
    public int check(String host, byte[] key) {
        String fingerprint;
        try {
            fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(key));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        if (fingerprint.equals(trusted)) return OK;
        if (confirm != null && confirm.test(fingerprint)) {
            trusted = fingerprint;
            return OK;
        }
        rejected = true;
        return CHANGED;
    }

    String fingerprint() { return trusted; }
    boolean rejected() { return rejected; }
    @Override public String getKnownHostsRepositoryID() { return "Maven Deploy"; }
    @Override public HostKey[] getHostKey() { return new HostKey[0]; }
    @Override public HostKey[] getHostKey(String host, String type) { return new HostKey[0]; }
    @Override public void add(HostKey key, UserInfo info) { throw new UnsupportedOperationException(); }
    @Override public void remove(String host, String type) { throw new UnsupportedOperationException(); }
    @Override public void remove(String host, String type, byte[] key) { throw new UnsupportedOperationException(); }
}
