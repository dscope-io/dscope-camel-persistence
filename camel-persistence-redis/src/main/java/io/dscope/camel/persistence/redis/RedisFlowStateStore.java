package io.dscope.camel.persistence.redis;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.dscope.camel.persistence.core.AppendResult;
import io.dscope.camel.persistence.core.CacheStateStore;
import io.dscope.camel.persistence.core.PersistedEvent;
import io.dscope.camel.persistence.core.RehydratedState;
import io.dscope.camel.persistence.core.StateEnvelope;
import io.dscope.camel.persistence.core.exception.BackendUnavailableException;
import io.dscope.camel.persistence.core.exception.OptimisticConflictException;
import io.dscope.camel.persistence.core.exception.PersistenceException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

public class RedisFlowStateStore implements CacheStateStore {

    private static final String APPEND_SCRIPT = ""
        + "local base=tonumber(redis.call('GET',KEYS[4])) or 0\n"
        + "local ver=tonumber(redis.call('GET',KEYS[3])) or (base+redis.call('LLEN',KEYS[1]))\n"
        + "if ARGV[2]~='' and redis.call('SISMEMBER',KEYS[2],ARGV[2])==1 then return {'DUPLICATE',tostring(ver)} end\n"
        + "if ver~=tonumber(ARGV[1]) then return {'CONFLICT',tostring(ver)} end\n"
        + "local events=cjson.decode(ARGV[3]); local seq=ver\n"
        + "for _,event in ipairs(events) do seq=seq+1; event['sequence']=seq; if event['occurredAt']==nil then event['occurredAt']=ARGV[4] end; redis.call('RPUSH',KEYS[1],cjson.encode(event)) end\n"
        + "if ARGV[2]~='' then redis.call('SADD',KEYS[2],ARGV[2]) end; redis.call('SET',KEYS[3],tostring(seq)); return {'OK',tostring(seq)}";
    private static final String SNAPSHOT_SCRIPT = ""
        + "local base=tonumber(redis.call('GET',KEYS[3])) or 0; local head=tonumber(redis.call('GET',KEYS[2])) or (base+redis.call('LLEN',KEYS[4])); local req=tonumber(ARGV[1])\n"
        + "if req>head then return {'AHEAD',tostring(head)} end\n"
        + "local old=redis.call('GET',KEYS[1]); if old and req<tonumber(cjson.decode(old)['snapshotVersion']) then return {'STALE',tostring(head)} end\n"
        + "redis.call('SET',KEYS[1],ARGV[2]); redis.call('SET',KEYS[2],tostring(head)); return {'OK',tostring(head)}";
    private static final String REPLACE_SCRIPT = ""
        + "redis.call('DEL',KEYS[1],KEYS[2],KEYS[3],KEYS[4],KEYS[5]); redis.call('SET',KEYS[1],ARGV[1]); redis.call('SET',KEYS[4],ARGV[2]); redis.call('SET',KEYS[5],ARGV[3]);\n"
        + "for _,event in ipairs(cjson.decode(ARGV[4])) do redis.call('RPUSH',KEYS[2],cjson.encode(event)) end; return 'OK'";

    private final ObjectMapper mapper = new ObjectMapper();
    private final JedisPool jedisPool;
    private final String keyPrefix;
    private final int maxReplayEvents;

    public RedisFlowStateStore(String redisUri, String keyPrefix) { this(redisUri, keyPrefix, 500); }
    public RedisFlowStateStore(String redisUri, String keyPrefix, int maxReplayEvents) {
        jedisPool = new JedisPool(redisUri);
        this.keyPrefix = keyPrefix == null || keyPrefix.isBlank() ? "camel:state" : keyPrefix;
        this.maxReplayEvents = Math.max(10, maxReplayEvents);
    }

    @Override
    public RehydratedState rehydrate(String flowType, String flowId) {
        try (Jedis jedis = jedisPool.getResource()) {
            StateEnvelope snapshot = envelope(jedis.get(snapshotKey(flowType, flowId)), flowType, flowId);
            long head = version(jedis, flowType, flowId);
            long replay = head - snapshot.snapshotVersion();
            if (replay > maxReplayEvents) throw new PersistenceException("Redis replay limit exceeded for " + flowType + "/" + flowId + ": " + replay);
            StateEnvelope resolved = new StateEnvelope(flowType, flowId, head, snapshot.snapshotVersion(), snapshot.snapshot(), snapshot.lastUpdatedAt(), snapshot.metadata());
            return new RehydratedState(resolved, readEvents(jedis, flowType, flowId, snapshot.snapshotVersion(), (int) replay));
        } catch (PersistenceException e) { throw e;
        } catch (Exception e) { throw new BackendUnavailableException("Redis rehydrate failed for " + flowType + "/" + flowId, e); }
    }

    @Override
    public AppendResult appendEvents(String flowType, String flowId, long expectedVersion, List<PersistedEvent> events, String idempotencyKey) {
        try (Jedis jedis = jedisPool.getResource()) {
            @SuppressWarnings("unchecked") List<String> result = (List<String>) jedis.eval(APPEND_SCRIPT,
                keys(flowType, flowId, eventsKey(flowType, flowId), idemKey(flowType, flowId), headKey(flowType, flowId), baseKey(flowType, flowId)),
                List.of(Long.toString(expectedVersion), idempotencyKey == null ? "" : idempotencyKey,
                    mapper.writeValueAsString(withoutSequences(events == null ? List.of() : events)), Instant.now().toString()));
            long actual = Long.parseLong(result.get(1));
            if ("DUPLICATE".equals(result.get(0))) return new AppendResult(actual, actual, true);
            if ("CONFLICT".equals(result.get(0))) throw new OptimisticConflictException("Version conflict for " + flowType + "/" + flowId + ": expected " + expectedVersion + " actual " + actual);
            return new AppendResult(expectedVersion, actual, false);
        } catch (OptimisticConflictException e) { throw e;
        } catch (Exception e) { throw new BackendUnavailableException("Redis append failed for " + flowType + "/" + flowId, e); }
    }

    @Override
    public void writeSnapshot(String flowType, String flowId, long version, JsonNode snapshotJson, Map<String, Object> metadata) {
        StateEnvelope envelope = new StateEnvelope(flowType, flowId, version, version, snapshotJson == null ? mapper.createObjectNode() : snapshotJson, Instant.now().toString(), metadata == null ? Map.of() : metadata);
        try (Jedis jedis = jedisPool.getResource()) {
            @SuppressWarnings("unchecked") List<String> result = (List<String>) jedis.eval(SNAPSHOT_SCRIPT,
                keys(flowType, flowId, snapshotKey(flowType, flowId), headKey(flowType, flowId), baseKey(flowType, flowId), eventsKey(flowType, flowId)),
                List.of(Long.toString(version), mapper.writeValueAsString(envelope)));
            if (!"OK".equals(result.get(0))) throw new OptimisticConflictException("Snapshot version " + version + " is invalid for " + flowType + "/" + flowId);
        } catch (OptimisticConflictException e) { throw e;
        } catch (Exception e) { throw new BackendUnavailableException("Redis snapshot write failed for " + flowType + "/" + flowId, e); }
    }

    @Override
    public List<PersistedEvent> readEvents(String flowType, String flowId, long afterVersion, int limit) {
        try (Jedis jedis = jedisPool.getResource()) { return readEvents(jedis, flowType, flowId, afterVersion, limit); }
        catch (IOException e) { throw new BackendUnavailableException("Redis read events failed for " + flowType + "/" + flowId, e); }
    }

    @Override
    public void replaceState(RehydratedState state) {
        StateEnvelope e = state.envelope();
        try (Jedis jedis = jedisPool.getResource()) {
            jedis.eval(REPLACE_SCRIPT, keys(e.flowType(), e.flowId(), snapshotKey(e.flowType(), e.flowId()), eventsKey(e.flowType(), e.flowId()), idemKey(e.flowType(), e.flowId()), headKey(e.flowType(), e.flowId()), baseKey(e.flowType(), e.flowId())),
                List.of(mapper.writeValueAsString(e), Long.toString(e.snapshotVersion()), Long.toString(e.version()), mapper.writeValueAsString(state.tailEvents())));
        } catch (Exception ex) { throw new BackendUnavailableException("Redis cache replacement failed for " + e.flowType() + "/" + e.flowId(), ex); }
    }

    @Override public void close() { jedisPool.close(); }

    private List<PersistedEvent> readEvents(Jedis jedis, String type, String id, long after, int limit) throws IOException {
        if (limit <= 0) return List.of();
        long base = number(jedis.get(baseKey(type, id)), 0L);
        List<String> rows = jedis.lrange(eventsKey(type, id), Math.max(0L, after - base), Math.max(0L, after - base) + limit - 1L);
        List<PersistedEvent> result = new ArrayList<>(rows.size());
        for (String row : rows) result.add(mapper.readValue(row, PersistedEvent.class));
        return result;
    }
    private long version(Jedis jedis, String type, String id) { long base = number(jedis.get(baseKey(type, id)), 0L); return number(jedis.get(headKey(type, id)), base + jedis.llen(eventsKey(type, id))); }
    private StateEnvelope envelope(String raw, String type, String id) throws IOException { return raw == null ? new StateEnvelope(type, id, 0, 0, mapper.createObjectNode(), Instant.EPOCH.toString(), Map.of()) : mapper.readValue(raw, StateEnvelope.class); }
    private List<Map<String,Object>> withoutSequences(List<PersistedEvent> events) { List<Map<String,Object>> result = new ArrayList<>(events.size()); for (PersistedEvent event : events) { Map<String,Object> item = mapper.convertValue(event, new TypeReference<Map<String,Object>>() {}); item.remove("sequence"); result.add(item); } return result; }
    private static long number(String value, long fallback) { return value == null ? fallback : Long.parseLong(value); }
    private List<String> keys(String type, String id, String... values) { return List.of(values); }
    private String snapshotKey(String type, String id) { return key(type, id, "snapshot"); }
    private String eventsKey(String type, String id) { return key(type, id, "events"); }
    private String idemKey(String type, String id) { return key(type, id, "idem"); }
    private String headKey(String type, String id) { return key(type, id, "head"); }
    private String baseKey(String type, String id) { return key(type, id, "base"); }
    private String key(String type, String id, String suffix) { return keyPrefix + ":" + encode(type) + ":" + encode(id) + ":" + suffix; }
    private static String encode(String value) { return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8)); }
}
