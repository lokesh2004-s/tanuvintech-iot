// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.mail;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.StringUtils;

/**
 * Outgoing mail server from the environment only ({@code TVT_MAIL_*}, docs/OPERATIONS.md "Outgoing mail").
 * <p>
 * CE keeps the mail server in the "mail" admin setting, edited on the Mail server settings page. Tanuvintech keeps
 * secrets in environment variables only (ARCHITECTURE.md §9), so the CE mail service is built from these values,
 * the settings page is hidden and saving the "mail" admin setting is refused.
 */
@Component
public class TvtMailSettings {

    public static final String ENV_HINT = "Set the TVT_MAIL_* environment variables (docs/OPERATIONS.md \"Outgoing mail\")";

    private final String host;
    private final int port;
    private final String protocol;
    private final String username;
    private final String password;
    private final String from;
    private final boolean starttls;
    private final String tlsVersion;
    private final long timeoutMs;

    public TvtMailSettings(@Value("${tvt.mail.host:}") String host,
                           @Value("${tvt.mail.port:25}") int port,
                           @Value("${tvt.mail.protocol:smtp}") String protocol,
                           @Value("${tvt.mail.username:}") String username,
                           @Value("${tvt.mail.password:}") String password,
                           @Value("${tvt.mail.from:}") String from,
                           @Value("${tvt.mail.starttls:false}") boolean starttls,
                           @Value("${tvt.mail.tls-version:TLSv1.2}") String tlsVersion,
                           @Value("${tvt.mail.timeout-ms:10000}") long timeoutMs) {
        this.host = host == null ? "" : host.trim();
        this.port = port;
        this.protocol = "smtps".equalsIgnoreCase(protocol) ? "smtps" : "smtp";
        this.username = username == null ? "" : username;
        this.password = password == null ? "" : password;
        this.from = from == null ? "" : from.trim();
        this.starttls = starttls;
        this.tlsVersion = tlsVersion;
        this.timeoutMs = timeoutMs;
    }

    public boolean isConfigured() {
        return StringUtils.isNotBlank(host);
    }

    public String getFrom() {
        return StringUtils.isNotBlank(from) ? from : (StringUtils.isNotBlank(username) ? username : "noreply@" + host);
    }

    /** The CE "mail" admin-setting JSON (the shape TbMailSender reads), including the password. Server side only. */
    public ObjectNode toCeJson() {
        ObjectNode json = toPublicJson();
        json.put("password", password);
        return json;
    }

    /** The same without the password, for GET /api/admin/settings/mail. */
    public ObjectNode toPublicJson() {
        ObjectNode json = JacksonUtil.newObjectNode();
        json.put("mailFrom", getFrom());
        json.put("smtpProtocol", protocol);
        json.put("smtpHost", host);
        json.put("smtpPort", String.valueOf(port));
        json.put("timeout", String.valueOf(timeoutMs));
        json.put("enableTls", starttls);
        json.put("tlsVersion", tlsVersion);
        json.put("username", username);
        json.put("enableProxy", false);
        json.put("enableOauth2", false);
        json.put("showChangePassword", false);
        json.put("tvtManagedByEnvironment", true);
        return json;
    }

}
