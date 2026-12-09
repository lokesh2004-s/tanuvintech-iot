// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.security.login;

import lombok.Getter;
import org.springframework.security.core.AuthenticationException;

/** Login refused by a rate limit or an IP lockout. Answered with 429 and a Retry-After header. */
@Getter
public class LoginThrottledException extends AuthenticationException {

    private final long retryAfterSeconds;

    public LoginThrottledException(String msg, long retryAfterSeconds) {
        super(msg);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

}
