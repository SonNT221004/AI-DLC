/**
 * Module Connection: luồng OAuth 2.0 tới Atlassian (Confluence + Jira) và GitHub App.
 * Token nằm trong SecretStore; DB chỉ giữ tham chiếu. Không cấp quyền merge PR.
 */
@ApplicationModule(displayName = "Connection")
package com.aidlc.backend.connection;

import org.springframework.modulith.ApplicationModule;
