// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
package org.tanuvintech.server.apidocs;

import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.nio.charset.StandardCharsets;

/**
 * Takes the upstream product name out of the generated API documentation ({@code /v3/api-docs}, open without login).
 * The texts come from annotations in some 150 upstream classes; changing the finished document leaves those files as
 * they are. Java class names ({@code org.thingsboard...}) and service types ({@code TB-CORE}) stay: they are values the
 * API accepts (LEDGER tvt_m8_api_identifiers).
 */
@ControllerAdvice
public class ApiDocsBranding implements ResponseBodyAdvice<Object> {

    private static final String[][] RULES = {
            {"https?://(www\\.)?thingsboard\\.io/docs[^\\s)\"'\\\\<]*", "/docs/"},
            {"https?://github\\.com/thingsboard/[^\\s)\"'\\\\<]*", "/docs/"},
            {"@thingsboard\\.(org|io)", "@example.com"},
            {"//(www\\.)?thingsboard\\.(org|io)", "//example.com"},
            {"\\bthingsboard\\.(org|io|cloud)\\b", "tanuvintech"},
            {"\\bthingsboard-(?=[a-z])", "tanuvintech-"},
            {"tb-resource-controller", "resource-controller"},
            {"Tb Resource Controller", "Resource Controller"},
            {"(?<!\\.)Things[Bb]oard", "Tanuvintech"},
            {"(?:\\b|(?<=\\\\n))TB\\b(?!-)", "Tanuvintech"},
    };

    private record Rewritten(String source, byte[] result) {
    }

    /** The document is large and changes only with the server, so the last one is kept. */
    private volatile Rewritten last;

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return returnType.getContainingClass().getName().startsWith("org.springdoc.");
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (!(body instanceof byte[] bytes)) {
            return body;
        }
        String source = new String(bytes, StandardCharsets.UTF_8);
        Rewritten cached = last;
        if (cached == null || !cached.source().equals(source)) {
            cached = new Rewritten(source, rewrite(source).getBytes(StandardCharsets.UTF_8));
            last = cached;
        }
        return cached.result();
    }

    static String rewrite(String document) {
        for (String[] rule : RULES) {
            document = document.replaceAll(rule[0], rule[1]);
        }
        return document;
    }

}
