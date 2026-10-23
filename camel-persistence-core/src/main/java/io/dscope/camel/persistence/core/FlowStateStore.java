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
package io.dscope.camel.persistence.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

public interface FlowStateStore extends AutoCloseable {

    RehydratedState rehydrate(String flowType, String flowId);

    AppendResult appendEvents(
        String flowType,
        String flowId,
        long expectedVersion,
        List<PersistedEvent> events,
        String idempotencyKey
    );

    void writeSnapshot(String flowType, String flowId, long version, JsonNode snapshotJson, Map<String, Object> metadata);

    List<PersistedEvent> readEvents(String flowType, String flowId, long afterVersion, int limit);

    @Override
    default void close() {
        // Stores without owned resources do not need cleanup.
    }
}
