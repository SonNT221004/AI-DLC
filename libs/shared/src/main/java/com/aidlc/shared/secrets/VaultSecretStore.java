package com.aidlc.shared.secrets;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.vault.core.VaultTemplate;
import org.springframework.vault.core.VaultVersionedKeyValueOperations;
import org.springframework.vault.support.Versioned;

/**
 * HashiCorp Vault, KV v2. Mọi path nằm dưới {@code <mount>/data/<prefix>/<path>}.
 * {@link #delete} xóa vĩnh viễn mọi version (xóa metadata).
 */
public class VaultSecretStore implements SecretStore {

    private final VaultTemplate vault;
    private final VaultVersionedKeyValueOperations kv;
    private final String mount;
    private final String prefix;

    public VaultSecretStore(VaultTemplate vault, String mount, String prefix) {
        this.vault = vault;
        this.mount = SecretStore.validatePath(mount);
        this.kv = vault.opsForVersionedKeyValue(this.mount);
        this.prefix = prefix == null || prefix.isBlank() ? "" : SecretStore.validatePath(prefix) + "/";
    }

    @Override
    public void put(String path, Map<String, String> data) {
        kv.put(full(path), new LinkedHashMap<>(data));
    }

    @Override
    public Optional<Map<String, String>> get(String path) {
        Versioned<Map<String, Object>> v = kv.get(full(path));
        if (v == null || !v.hasData() || v.getData() == null) {
            return Optional.empty();
        }
        Map<String, String> out = new LinkedHashMap<>();
        v.getData().forEach((k, val) -> out.put(k, val == null ? "" : String.valueOf(val)));
        return Optional.of(Map.copyOf(out));
    }

    @Override
    public void delete(String path) {
        // KV v2: DELETE <mount>/metadata/<path> xóa mọi version và metadata.
        vault.delete(mount + "/metadata/" + full(path));
    }

    private String full(String path) {
        return prefix + SecretStore.validatePath(path);
    }
}
