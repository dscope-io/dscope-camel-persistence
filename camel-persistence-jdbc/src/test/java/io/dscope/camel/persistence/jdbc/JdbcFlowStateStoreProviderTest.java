/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.dscope.camel.persistence.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dscope.camel.persistence.core.FlowStateStore;
import io.dscope.camel.persistence.core.PersistedEvent;
import io.dscope.camel.persistence.core.PersistenceConfiguration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JdbcFlowStateStoreProviderTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void createsStoreWithPooledDatasourceByDefault() {
        FlowStateStore store = new JdbcFlowStateStoreProvider().create(configuration("camelPersistenceProviderPool"));

        store.appendEvents("agent.conversation", "provider-default", 0L, List.of(event("provider-default")), "idem-1");

        assertEquals(1, store.readEvents("agent.conversation", "provider-default", 0L, 10).size());
    }

    @Test
    void createsStoreWithDirectJdbcWhenPoolDisabled() {
        PersistenceConfiguration configuration = configuration("camelPersistenceProviderDirect");
        Properties properties = new Properties();
        properties.setProperty(PersistenceConfiguration.JDBC_URL, configuration.jdbcUrl());
        properties.setProperty(PersistenceConfiguration.JDBC_POOL_ENABLED, "false");

        FlowStateStore store = new JdbcFlowStateStoreProvider().create(PersistenceConfiguration.fromProperties(properties));

        store.appendEvents("agent.conversation", "provider-direct", 0L, List.of(event("provider-direct")), "idem-2");

        assertEquals(1, store.readEvents("agent.conversation", "provider-direct", 0L, 10).size());
    }

    private PersistenceConfiguration configuration(String dbNamePrefix) {
        String dbName = dbNamePrefix + UUID.randomUUID().toString().replace("-", "");
        Properties properties = new Properties();
        properties.setProperty(PersistenceConfiguration.JDBC_URL, "jdbc:derby:memory:" + dbName + ";create=true");
        return PersistenceConfiguration.fromProperties(properties);
    }

    private PersistedEvent event(String conversationId) {
        return new PersistedEvent(
            UUID.randomUUID().toString(),
            "agent.conversation",
            conversationId,
            0,
            "assistant.message",
            mapper.valueToTree(Map.of("text", "hello")),
            Instant.now().toString(),
            null
        );
    }
}
