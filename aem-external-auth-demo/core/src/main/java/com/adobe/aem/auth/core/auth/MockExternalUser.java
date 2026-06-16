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
import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalUser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Represents a user fetched from the mock IDP.
 * Oak's DefaultSyncHandler maps the properties returned here onto the JCR user node.
 *
 * Property mapping (configured in DefaultSyncHandler OSGi config):
 *   profile/email      <- email
 *   profile/givenName  <- firstName
 *   profile/familyName <- lastName
 */
public class MockExternalUser implements ExternalUser {

    private final ExternalIdentityRef ref;
    private final String principalName;
    private final Map<String, Object> properties;
    private final List<ExternalIdentityRef> declaredGroups;

    public MockExternalUser(String idpName, IdpUserData data) {
        this.ref = new ExternalIdentityRef(data.id, idpName);
        this.principalName = data.id;

        this.properties = new HashMap<>();
        this.properties.put("email", data.email);
        this.properties.put("firstName", data.firstName);
        this.properties.put("lastName", data.lastName);

        this.declaredGroups = new ArrayList<>();
        if (data.groups != null) {
            for (String groupId : data.groups) {
                declaredGroups.add(new ExternalIdentityRef(groupId, idpName));
            }
        }
    }

    @Override
    public ExternalIdentityRef getExternalId() {
        return ref;
    }

    @Override
    public String getId() {
        return ref.getId();
    }

    @Override
    public String getPrincipalName() {
        return principalName;
    }

    /**
     * The intermediate path under /home/users where this user's JCR node is created.
     * Result: /home/users/aem-external-auth-demo/testuser
     */
    @Override
    public String getIntermediatePath() {
        return "aem-external-auth-demo";
    }

    /**
     * Groups this user belongs to as IDP references.
     * DefaultSyncHandler follows these refs and ensures the user is a member of the
     * corresponding JCR groups, creating the rep:Group nodes if they don't exist.
     */
    @Override
    public Iterable<ExternalIdentityRef> getDeclaredGroups() {
        return declaredGroups;
    }

    @Override
    public Map<String, ?> getProperties() {
        return properties;
    }
}
