package com.aidlc.shared.secrets;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Bản local cho dev: mỗi path một file trong thư mục gốc, nội dung là JSON mã hóa AES-256-GCM.
 * Định dạng file: {@code base64(iv[12] || ciphertext+tag)}. Path được dùng làm AAD, nên đổi tên
 * file sang path khác sẽ không giải mã được.
 */
public class LocalEncryptedFileSecretStore implements SecretStore {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final TypeReference<Map<String, String>> MAP = new TypeReference<>() {
    };

    private final Path root;
    private final SecretKeySpec key;
    private final ObjectMapper mapper = new ObjectMapper();
    private final SecureRandom random = new SecureRandom();

    /**
     * @param root      thư mục chứa file
     * @param keyBase64 khóa 32 byte, mã hóa base64
     */
    public LocalEncryptedFileSecretStore(Path root, String keyBase64) {
        byte[] raw = Base64.getDecoder().decode(keyBase64);
        if (raw.length != 32) {
            throw new IllegalArgumentException("local secret key must be 32 bytes (base64), got " + raw.length);
        }
        this.root = root.toAbsolutePath().normalize();
        this.key = new SecretKeySpec(raw, "AES");
    }

    @Override
    public synchronized void put(String path, Map<String, String> data) {
        Path file = fileFor(path);
        try {
            Files.createDirectories(file.getParent());
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, iv, path);
            byte[] encrypted = cipher.doFinal(mapper.writeValueAsBytes(data));
            byte[] out = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, Base64.getEncoder().encode(out));
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot encrypt secret", e);
        }
    }

    @Override
    public synchronized Optional<Map<String, String>> get(String path) {
        Path file = fileFor(path);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try {
            byte[] all = Base64.getDecoder().decode(Files.readAllBytes(file));
            byte[] iv = java.util.Arrays.copyOfRange(all, 0, IV_BYTES);
            byte[] encrypted = java.util.Arrays.copyOfRange(all, IV_BYTES, all.length);
            byte[] plain = cipher(Cipher.DECRYPT_MODE, iv, path).doFinal(encrypted);
            return Optional.of(Map.copyOf(mapper.readValue(plain, MAP)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot decrypt secret at " + path, e);
        }
    }

    @Override
    public synchronized void delete(String path) {
        try {
            Files.deleteIfExists(fileFor(path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Cipher cipher(int mode, byte[] iv, String path) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(path.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private Path fileFor(String path) {
        Path file = root.resolve(SecretStore.validatePath(path) + ".secret").normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("invalid secret path: " + path);
        }
        return file;
    }
}
