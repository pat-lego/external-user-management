/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.adobe.aem.auth.core.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalGroup;
import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalIdentity;
import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalIdentityException;
import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalIdentityProvider;
import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalIdentityRef;
import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalUser;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.Designate;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.SimpleCredentials;
import javax.security.auth.login.LoginException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Oak ExternalIdentityProvider that delegates to an external Express-based identity service.
 *
 * Login flow:
 *  1. Browser submits credentials to AEM login page.
 *  2. JAAS ExternalLoginModule (wired via ExternalLoginModuleFactory OSGi config) calls
 *     authenticate() on this service.
 *  3. This provider POSTs { username, password } to POST /authenticate on the Express IDP.
 *     Every request carries "Authorization: Bearer <apiKey>" for service-to-service auth.
 *  4. The Express IDP validates credentials and returns user profile + group memberships.
 *  5. DefaultSyncHandler creates/updates the JCR user and group nodes.
 *  6. ACLs applied via repoinit on those groups control content access.
 *
 * To run the Express IDP locally:
 *   cd aem-mock-idp && cp .env.example .env && npm install && npm start
 */
@Component(
    service = ExternalIdentityProvider.class,
    immediate = true
)
@Designate(ocd = MockExternalIdentityProvider.Config.class)
public class MockExternalIdentityProvider implements ExternalIdentityProvider {

    @ObjectClassDefinition(
        name = "AEM External Auth Demo — External Identity Provider",
        description = "Authenticates users against the standalone Express IDP service."
    )
    @interface Config {
        @AttributeDefinition(
            name = "IDP Name",
            description = "Must match idpName in ExternalLoginModuleFactory config."
        )
        String idp_name() default "mock-idp";

        @AttributeDefinition(
            name = "IDP Base URL",
            description = "Base URL of the Express identity service (no trailing slash)."
        )
        String idp_base_url() default "http://localhost:3000";

        @AttributeDefinition(
            name = "API Key",
            description = "Shared secret sent as 'Authorization: Bearer <key>' on every request.",
            type = AttributeType.PASSWORD
        )
        String idp_api_key() default "mock-idp-secret-key";
    }

    private static final Logger log = LoggerFactory.getLogger(MockExternalIdentityProvider.class);

    private String idpName;
    private String baseUrl;
    private String apiKey;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Activate
    @Modified
    protected void activate(Config config) {
        this.idpName = config.idp_name();
        this.baseUrl = config.idp_base_url();
        this.apiKey  = config.idp_api_key();
        log.info("ExternalIdentityProvider activated: idpName={}, baseUrl={}", idpName, baseUrl);
    }

    // ── ExternalIdentityProvider contract ─────────────────────────────────────

    @Override
    public String getName() {
        return idpName;
    }

    /**
     * Called by ExternalLoginModule with the raw JCR credentials on every login attempt.
     * Returns a populated ExternalUser on success, null if credential type is unsupported,
     * or throws LoginException on a definitive authentication failure.
     */
    @Override
    public ExternalUser authenticate(javax.jcr.Credentials credentials) throws LoginException {
        if (!(credentials instanceof SimpleCredentials)) {
            return null;
        }
        SimpleCredentials sc = (SimpleCredentials) credentials;
        String username = sc.getUserID();
        String password = new String(sc.getPassword());

        try {
            Map<String, String> body = new HashMap<>();
            body.put("username", username);
            body.put("password", password);
            String jsonBody = objectMapper.writeValueAsString(body);

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/authenticate"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 401) {
                throw new LoginException("Invalid credentials for user: " + username);
            }
            if (response.statusCode() != 200) {
                log.warn("IDP returned HTTP {} for user {}", response.statusCode(), username);
                return null;
            }

            IdpUserData data = objectMapper.readValue(response.body(), IdpUserData.class);
            log.debug("IDP authenticated user={} groups={}", data.id, data.groups);
            return new MockExternalUser(idpName, data);

        } catch (LoginException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error contacting IDP for user {}", username, e);
            throw new LoginException("IDP communication error: " + e.getMessage());
        }
    }

    @Override
    public ExternalIdentity getIdentity(ExternalIdentityRef ref) throws ExternalIdentityException {
        if (!idpName.equals(ref.getProviderName())) {
            return null;
        }
        ExternalUser user = getUser(ref.getId());
        if (user != null) {
            return user;
        }
        return getGroup(ref.getId());
    }

    @Override
    public ExternalUser getUser(String userId) throws ExternalIdentityException {
        try {
            String body = get("/users/" + userId);
            if (body == null) {
                return null;
            }
            return new MockExternalUser(idpName, objectMapper.readValue(body, IdpUserData.class));
        } catch (IOException e) {
            throw new ExternalIdentityException("Failed to fetch user: " + userId, e);
        }
    }

    @Override
    public ExternalGroup getGroup(String groupId) throws ExternalIdentityException {
        try {
            String body = get("/groups/" + groupId);
            if (body == null) {
                return null;
            }
            return new MockExternalGroup(idpName, objectMapper.readValue(body, IdpGroupData.class));
        } catch (IOException e) {
            throw new ExternalIdentityException("Failed to fetch group: " + groupId, e);
        }
    }

    @Override
    public Iterator<ExternalUser> listUsers() throws ExternalIdentityException {
        try {
            String body = get("/users");
            if (body == null) {
                return Collections.emptyIterator();
            }
            List<IdpUserData> users = objectMapper.readValue(body, new TypeReference<List<IdpUserData>>() {});
            return users.stream()
                .map(d -> (ExternalUser) new MockExternalUser(idpName, d))
                .collect(Collectors.toList())
                .iterator();
        } catch (IOException e) {
            throw new ExternalIdentityException("Failed to list users", e);
        }
    }

    @Override
    public Iterator<ExternalGroup> listGroups() throws ExternalIdentityException {
        try {
            String body = get("/groups");
            if (body == null) {
                return Collections.emptyIterator();
            }
            List<IdpGroupData> groups = objectMapper.readValue(body, new TypeReference<List<IdpGroupData>>() {});
            return groups.stream()
                .map(d -> (ExternalGroup) new MockExternalGroup(idpName, d))
                .collect(Collectors.toList())
                .iterator();
        } catch (IOException e) {
            throw new ExternalIdentityException("Failed to list groups", e);
        }
    }

    // ── Internal helpers ───────────────────────────────────────────────────────

    /**
     * GETs the given path on the IDP, adding the Bearer token header.
     * Returns the response body, null on 404, throws IOException on other errors.
     */
    private String get(String path) throws IOException {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .header("Authorization", "Bearer " + apiKey)
                .GET()
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return null;
            }
            if (response.statusCode() != 200) {
                throw new IOException("IDP returned HTTP " + response.statusCode() + " for " + path);
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("HTTP request interrupted", e);
        }
    }
}
