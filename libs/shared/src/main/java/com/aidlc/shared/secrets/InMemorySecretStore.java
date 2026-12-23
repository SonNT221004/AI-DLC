package com.aidlc.shared.secrets;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Chỉ dùng cho test. Mất dữ liệu khi tắt tiến trình. */
public class InMemorySecretStore implements SecretStore {

    private final Map<String, Map<String, String>> data = new ConcurrentHashMap<>();

    @Override
    public void put(String path, Map<String, String> values) {
        data.put(SecretStore.validatePath(path), Map.copyOf(values));
    }

    @Override
    public Optional<Map<String, String>> get(String path) {
        return Optional.ofNullable(data.get(SecretStore.validatePath(path)));
    }

    @Override
    public void delete(String path) {
        data.remove(SecretStore.validatePath(path));
    }
}
