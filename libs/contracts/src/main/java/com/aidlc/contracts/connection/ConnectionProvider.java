package com.aidlc.contracts.connection;

/**
 * Nhà cung cấp kết nối OAuth. Confluence và Jira dùng chung một kết nối Atlassian (OAuth 2.0 3LO,
 * một token cho cả hai sản phẩm trên cùng site).
 */
public enum ConnectionProvider {
    ATLASSIAN,
    GITHUB
}
