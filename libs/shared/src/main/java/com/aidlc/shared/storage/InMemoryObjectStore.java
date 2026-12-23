package com.aidlc.shared.storage;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;

/** Chỉ dùng cho test: mất dữ liệu khi restart. */
public class InMemoryObjectStore implements ObjectStore {

    private final ConcurrentSkipListMap<String, byte[]> objects = new ConcurrentSkipListMap<>();

    @Override
    public void put(String key, byte[] content, String contentType) {
        objects.put(ObjectStore.checkKey(key), content.clone());
    }

    @Override
    public Optional<byte[]> get(String key) {
        byte[] value = objects.get(ObjectStore.checkKey(key));
        return Optional.ofNullable(value == null ? null : value.clone());
    }

    @Override
    public List<String> list(String prefix) {
        return objects.keySet().stream().filter(k -> k.startsWith(prefix)).toList();
    }
}
