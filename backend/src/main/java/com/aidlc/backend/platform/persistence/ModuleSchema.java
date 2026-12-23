package com.aidlc.backend.platform.persistence;

/**
 * Mỗi module khai báo một bean: schema riêng của module và thư mục migration Flyway của nó.
 * Một database, mỗi module một schema; module không truy vấn schema của module khác.
 *
 * @param schema   tên schema PostgreSQL, ví dụ {@code user_org}
 * @param location thư mục migration, ví dụ {@code classpath:db/migration/user_org}
 */
public record ModuleSchema(String schema, String location) {

    public static ModuleSchema of(String schema) {
        return new ModuleSchema(schema, "classpath:db/migration/" + schema);
    }
}
