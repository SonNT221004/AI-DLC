package com.aidlc.agent;

import java.util.List;
import java.util.Optional;

/** Workspace của job nhìn từ agent: đọc file hiện có, ghi output của bước. */
public interface AgentWorkspace {

    /** Nội dung file mới nhất; rỗng nếu chưa có (input tùy chọn, ví dụ codekb ở dự án greenfield). */
    Optional<String> read(String path);

    /** Mọi file đang có trong workspace. */
    List<String> paths();

    /** Ghi (ghi đè) một output. */
    void write(String path, String content);
}
