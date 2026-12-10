// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: codes follow docs/WEBSOCKET.md "Error codes" (designed): 1 bad request, 2 unauthorized
// (expired token), 3 forbidden (outside the caller's scope), 4 limit exceeded, 5 internal. CE used 1 internal,
// 2 bad request, 3 unauthorized; the forked UI shows errorMsg for any non-zero code, so it is not affected.
package org.thingsboard.server.service.subscription;

public enum SubscriptionErrorCode {

    NO_ERROR(0),
    BAD_REQUEST(1, "Bad request"),
    UNAUTHORIZED(2, "Unauthorized"),
    FORBIDDEN(3, "Forbidden"),
    LIMIT_EXCEEDED(4, "Limit exceeded"),
    INTERNAL_ERROR(5, "Internal Server error!");

    private final int code;
    private final String defaultMsg;

    private SubscriptionErrorCode(int code) {
        this(code, null);
    }

    private SubscriptionErrorCode(int code, String defaultMsg) {
        this.code = code;
        this.defaultMsg = defaultMsg;
    }

    public static SubscriptionErrorCode forCode(int code) {
        for (SubscriptionErrorCode errorCode : SubscriptionErrorCode.values()) {
            if (errorCode.getCode() == code) {
                return errorCode;
            }
        }
        throw new IllegalArgumentException("Invalid error code: " + code);
    }

    public int getCode() {
        return code;
    }

    public String getDefaultMsg() {
        return defaultMsg;
    }
}
