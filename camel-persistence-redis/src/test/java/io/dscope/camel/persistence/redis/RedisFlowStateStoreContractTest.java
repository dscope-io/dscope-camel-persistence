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
package io.dscope.camel.persistence.redis;

import io.dscope.camel.persistence.core.FlowStateStore;
import io.dscope.camel.persistence.core.AppendResult;
import io.dscope.camel.persistence.core.PersistedEvent;
import io.dscope.camel.persistence.core.exception.OptimisticConflictException;
import io.dscope.camel.persistence.testkit.FlowStateStoreContractSuite;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RedisFlowStateStoreContractTest extends FlowStateStoreContractSuite {

    @Override
    protected FlowStateStore createStore() {
        String uri = System.getProperty("camel.persistence.test.redis.uri", "redis://localhost:6379");
        Assumptions.assumeTrue(isRedisReachable(uri),
            "Redis is not reachable at " + uri + ". Set -Dcamel.persistence.test.redis.uri to run Redis contract tests.");
        String keyPrefix = "camel:state:contract:" + UUID.randomUUID().toString().replace("-", "");
        return new RedisFlowStateStore(uri, keyPrefix);
    }

    @Override
    protected String flowType() {
        return "redis.contract.flow";
    }

    @Test
    void retriesTheSameCommandBeforeCheckingTheExpectedVersion() {
        FlowStateStore store = createStore();
        String flowId = flowId();
        PersistedEvent event = event(flowId, "state.created", Map.of("state", "CREATED"));

        store.appendEvents(flowType(), flowId, 0L, List.of(event), "same-command");
        AppendResult retry = store.appendEvents(flowType(), flowId, 0L, List.of(event), "same-command");

        assertEquals(true, retry.duplicate());
        assertEquals(1L, retry.nextVersion());
    }

    @Test
    void rejectsSnapshotsAheadOfTheEventHead() {
        FlowStateStore store = createStore();
        String flowId = flowId();

        assertThrows(
            OptimisticConflictException.class,
            () -> store.writeSnapshot(flowType(), flowId, 1L, mapper().createObjectNode(), Map.of())
        );
    }

    private com.fasterxml.jackson.databind.ObjectMapper mapper() {
        return new com.fasterxml.jackson.databind.ObjectMapper();
    }

    private boolean isRedisReachable(String uri) {
        try (JedisPool pool = new JedisPool(uri); Jedis jedis = pool.getResource()) {
            return "PONG".equalsIgnoreCase(jedis.ping());
        } catch (Exception ignored) {
            return false;
        }
    }
}
