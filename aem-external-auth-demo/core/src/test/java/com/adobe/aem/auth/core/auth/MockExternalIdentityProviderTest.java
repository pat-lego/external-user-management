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

import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalIdentityRef;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Iterator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the ExternalUser/Group model objects.
 *
 * These tests verify the data-mapping layer — what Oak's DefaultSyncHandler will
 * receive after the IDP authenticates a user. HTTP-level tests of MockIdpServlet
 * are integration tests and require a running AEM instance.
 */
class MockExternalIdentityProviderTest {

    private static final String IDP_NAME = "mock-idp";

    @Test
    void testExternalUserProperties() {
        IdpUserData data = new IdpUserData();
        data.id = "testuser";
        data.email = "testuser@example.com";
        data.firstName = "Test";
        data.lastName = "User";
        data.groups = Arrays.asList("content-authors");

        MockExternalUser user = new MockExternalUser(IDP_NAME, data);

        assertEquals("testuser", user.getId());
        assertEquals("testuser", user.getPrincipalName());
        assertEquals(IDP_NAME, user.getExternalId().getProviderName());
        assertEquals("aem-external-auth-demo", user.getIntermediatePath());
        assertEquals("testuser@example.com", user.getProperties().get("email"));
        assertEquals("Test", user.getProperties().get("firstName"));
        assertEquals("User", user.getProperties().get("lastName"));
    }

    @Test
    void testExternalUserGroupMemberships() {
        IdpUserData data = new IdpUserData();
        data.id = "testuser";
        data.email = "testuser@example.com";
        data.firstName = "Test";
        data.lastName = "User";
        data.groups = Arrays.asList("content-authors", "site-admins");

        MockExternalUser user = new MockExternalUser(IDP_NAME, data);

        Iterator<ExternalIdentityRef> groups = user.getDeclaredGroups().iterator();
        assertTrue(groups.hasNext(), "User should have at least one group");
        assertEquals("content-authors", groups.next().getId());
        assertEquals("site-admins", groups.next().getId());
        assertFalse(groups.hasNext());
    }

    @Test
    void testExternalUserWithNoGroups() {
        IdpUserData data = new IdpUserData();
        data.id = "standalone";
        data.email = "standalone@example.com";
        data.firstName = "Stand";
        data.lastName = "Alone";
        data.groups = null;

        MockExternalUser user = new MockExternalUser(IDP_NAME, data);
        assertFalse(user.getDeclaredGroups().iterator().hasNext(),
            "User with null groups should return empty iterable");
    }

    @Test
    void testExternalGroupProperties() {
        IdpGroupData data = new IdpGroupData();
        data.id = "content-authors";
        data.displayName = "Content Authors";
        data.members = Arrays.asList("testuser", "adminuser");

        MockExternalGroup group = new MockExternalGroup(IDP_NAME, data);

        assertEquals("content-authors", group.getId());
        assertEquals("content-authors", group.getPrincipalName());
        assertEquals(IDP_NAME, group.getExternalId().getProviderName());
        assertEquals("aem-external-auth-demo", group.getIntermediatePath());
        assertEquals("Content Authors", group.getProperties().get("displayName"));
        assertFalse(group.getDeclaredGroups().iterator().hasNext(),
            "Groups are not nested in this example");
        assertTrue(group.getDeclaredMembers().isEmpty(),
            "Membership is driven from the user side");
    }

    @Test
    void testExternalIdentityRefFormat() {
        IdpUserData data = new IdpUserData();
        data.id = "testuser";
        data.groups = Arrays.asList("content-authors");

        MockExternalUser user = new MockExternalUser(IDP_NAME, data);

        // Oak stores the external ID as "userId;idpName" — verify the ref is well-formed
        ExternalIdentityRef ref = user.getExternalId();
        assertEquals("testuser", ref.getId());
        assertEquals("mock-idp", ref.getProviderName());
        // getString() is the serialized form Oak persists in rep:externalId
        assertNotNull(ref.getString());
    }
}
