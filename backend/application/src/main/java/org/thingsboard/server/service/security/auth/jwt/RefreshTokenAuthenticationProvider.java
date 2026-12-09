// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026: refresh tokens are single-use (rotation) and revocable; reuse revokes the session.
package org.thingsboard.server.service.security.auth.jwt;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.tanuvintech.server.security.token.RefreshTokenService;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.dao.user.UserService;
import org.thingsboard.server.service.security.system.SystemSecurityService;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.service.security.auth.AbstractAuthenticationProvider;
import org.thingsboard.server.service.security.auth.RefreshAuthenticationToken;
import org.thingsboard.server.service.security.auth.TokenOutdatingService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.model.token.JwtTokenFactory;
import org.thingsboard.server.service.security.model.token.RawAccessJwtToken;
import org.thingsboard.server.service.user.cache.UserAuthDetailsCache;

@Component
public class RefreshTokenAuthenticationProvider extends AbstractAuthenticationProvider {

    private final JwtTokenFactory tokenFactory;
    private final TokenOutdatingService tokenOutdatingService;
    // Tanuvintech: field-injected so upstream tests that construct this class keep compiling. Missing => refresh refused.
    @Autowired(required = false)
    private RefreshTokenService refreshTokenService;
    @Autowired(required = false)
    @Lazy
    private SystemSecurityService systemSecurityService;
    @Autowired(required = false)
    @Lazy
    private UserService userService;

    public RefreshTokenAuthenticationProvider(JwtTokenFactory jwtTokenFactory, UserAuthDetailsCache userAuthDetailsCache,
                                              CustomerService customerService, TokenOutdatingService tokenOutdatingService) {
        super(customerService, userAuthDetailsCache);
        this.tokenFactory = jwtTokenFactory;
        this.tokenOutdatingService = tokenOutdatingService;
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        Assert.notNull(authentication, "No authentication data provided");
        RawAccessJwtToken rawAccessToken = (RawAccessJwtToken) authentication.getCredentials();
        SecurityUser unsafeUser = tokenFactory.parseRefreshToken(rawAccessToken.token());
        UserPrincipal principal = unsafeUser.getUserPrincipal();

        SecurityUser securityUser;
        if (principal.getType() == UserPrincipal.Type.USER_NAME) {
            securityUser = authenticateByUserId(TenantId.SYS_TENANT_ID, unsafeUser.getId());
        } else {
            securityUser = authenticateByPublicId(principal.getValue());
        }
        securityUser.setSessionId(unsafeUser.getSessionId());
        if (tokenOutdatingService.isOutdated(rawAccessToken.token(), securityUser.getId())) {
            throw new CredentialsExpiredException("Token is outdated");
        }
        // Tanuvintech: single use. Unknown, revoked or reused tokens are refused; reuse revokes the whole session.
        if (refreshTokenService == null) {
            throw new CredentialsExpiredException("Refresh token store unavailable");
        }
        try {
            refreshTokenService.consume(rawAccessToken.token(), securityUser.getId(), unsafeUser.getSessionId());
        } catch (RefreshTokenService.RefreshTokenReuseException e) {
            auditReuse(securityUser, authentication, e);
            throw e;
        }

        return new RefreshAuthenticationToken(securityUser);
    }

    private void auditReuse(SecurityUser securityUser, Authentication authentication, Exception e) {
        try {
            if (systemSecurityService != null && userService != null) {
                User user = userService.findUserById(TenantId.SYS_TENANT_ID, securityUser.getId());
                if (user != null) {
                    systemSecurityService.logLoginAction(user, authentication.getDetails(), ActionType.LOGIN, e);
                }
            }
        } catch (Exception ignored) {
            // auditing must never turn a refusal into a success
        }
    }

    private SecurityUser authenticateByPublicId(String publicId) {
        return super.authenticateByPublicId(publicId, "Refresh token", null);
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return (RefreshAuthenticationToken.class.isAssignableFrom(authentication));
    }

}
