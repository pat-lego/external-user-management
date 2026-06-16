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

import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalGroup;
import org.apache.jackrabbit.oak.spi.security.authentication.external.ExternalIdentityRef;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Represents a group fetched from the mock IDP.
 * Oak's DefaultSyncHandler uses this to create/update a rep:Group node in the JCR.
 */
public class MockExternalGroup implements ExternalGroup {

    private final ExternalIdentityRef ref;
    private final String principalName;
    private final Map<String, Object> properties;

    public MockExternalGroup(String idpName, IdpGroupData data) {
        this.ref = new ExternalIdentityRef(data.id, idpName);
        this.principalName = data.id;
        this.properties = new HashMap<>();
        this.properties.put("displayName", data.displayName);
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

    @Override
    public String getIntermediatePath() {
        return "aem-external-auth-demo";
    }

    @Override
    public Iterable<ExternalIdentityRef> getDeclaredGroups() {
        return Collections.emptyList();
    }

    @Override
    public Map<String, ?> getProperties() {
        return properties;
    }

    /**
     * Membership is driven from the user side via MockExternalUser.getDeclaredGroups(),
     * so we return empty here. Oak's sync engine supports both directions.
     */
    @Override
    public Collection<ExternalIdentityRef> getDeclaredMembers() {
        return Collections.emptyList();
    }
}
