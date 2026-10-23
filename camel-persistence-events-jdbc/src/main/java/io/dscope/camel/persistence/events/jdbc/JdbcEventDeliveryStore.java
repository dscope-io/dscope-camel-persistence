package io.dscope.camel.persistence.events.jdbc;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Durable PostgreSQL journal, subscriptions and delivery leases. No protocol or application authorization. */
public class JdbcEventDeliveryStore {
    @FunctionalInterface public interface ConnectionSupplier { Connection get() throws SQLException; }
    public interface SecretCodec {
        String decrypt(String encrypted);
        String cursor(String audience,String recipient,long sequence);
        long cursorSequence(String cursor,String audience,String recipient);
    }
    public static final int MAX_DATA_BYTES = 65536;
    public static final long LEASE_MS = 60000;
    private final SecretCodec crypto;
    private final ConnectionSupplier connections;
    private final String prefix, routingKeysSql;
    private final Map<String,String> recipientFields;
    private final Set<String> filters;
    public JdbcEventDeliveryStore(SecretCodec crypto,ConnectionSupplier connections,String prefix,
            Map<String,String> recipientFields,Set<String> filters) {
        this.crypto=Objects.requireNonNull(crypto);this.connections=Objects.requireNonNull(connections);
        if(prefix==null || !prefix.matches("[a-z][a-z0-9_]{0,40}")) throw new IllegalArgumentException("Invalid table prefix");
        this.prefix=prefix;this.recipientFields=Map.copyOf(recipientFields);this.filters=Set.copyOf(filters);
        if(this.recipientFields.isEmpty() || this.recipientFields.values().stream().anyMatch(k->!k.matches("[A-Za-z][A-Za-z0-9_]{0,63}")))
            throw new IllegalArgumentException("Invalid stream recipient mappings");
        this.routingKeysSql=this.recipientFields.values().stream().distinct().sorted().map(k->" - '"+k+"'").collect(java.util.stream.Collectors.joining());
    }
    protected Connection getConnection() throws SQLException {return connections.get();}
    private <T> T transaction(io.dscope.camel.persistence.jdbc.JdbcUnitOfWork.Work<T> work) throws SQLException {
        return new io.dscope.camel.persistence.jdbc.JdbcUnitOfWork(this::getConnection).execute(work);
    }
    private static PreparedStatement statement(Connection c, String sql, Object... values) throws SQLException {
        PreparedStatement p = c.prepareStatement(sql);
        try {
            for (int i = 0; i < values.length; i++) p.setObject(i + 1, values[i]);
            return p;
        } catch (SQLException | RuntimeException e) { p.close(); throw e; }
    }
    private static int update(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement p = statement(c, sql, values)) { return p.executeUpdate(); }
    }
    private static String required(String value, String label) {
        if (value == null || value.isBlank() || value.length() > 4096) throw new IllegalArgumentException("Invalid " + label);
        return value;
    }
    private String audience(JSONObject p) {
        required(p.getString("kind"), "principal.kind");
        String a = p.getString("audience");
        if (!recipientFields.containsKey(a)) throw new IllegalArgumentException("Invalid principal.audience");
        return a;
    }
    private static String owner(JSONObject p) { return required(p.getString("id"), "principal.id"); }
    private String recipient(JSONObject p, JSONObject args) {
        String key=recipientFields.get(audience(p));
        for(String other:recipientFields.values()) if(!other.equals(key)&&args.has(other))
            throw new IllegalArgumentException("Wrong recipient filter");
        Object value=args.get(key);
        if(!(value instanceof String || value instanceof Number)) throw new IllegalArgumentException("Invalid recipient");
        return required(value.toString(),key);
    }
    private static void validateScalarArgs(JSONObject args) {
        Objects.requireNonNull(args,"args");
        for(String key:args.keySet()) {
            Object value=args.get(key);
            if(!(value instanceof String || value instanceof Number || value instanceof Boolean))
                throw new IllegalArgumentException("Unsupported event filter type");
        }
    }
    private void validateArgs(JSONObject args) {
        validateScalarArgs(args);
        for(String key:args.keySet()) if(!filters.contains(key)&&!recipientFields.containsValue(key))
            throw new IllegalArgumentException("Unsupported event filter");
    }
    /** Recursively ordered JSON, including arrays, for stable identities. */
    public static String canonical(Object value) {
        if (value instanceof JSONObject object) {
            List<String> keys = new ArrayList<>(object.keySet()); Collections.sort(keys);
            StringJoiner result = new StringJoiner(",", "{", "}");
            for (String key : keys) result.add(JSONObject.quote(key) + ":" + canonical(object.get(key)));
            return result.toString();
        }
        if (value instanceof JSONArray array) {
            StringJoiner result = new StringJoiner(",", "[", "]");
            for (int i = 0; i < array.length(); i++) result.add(canonical(array.get(i)));
            return result.toString();
        }
        return JSONObject.valueToString(value);
    }
    public static String subscriptionId(JSONObject principal, String name, JSONObject args, String url) {
        validateScalarArgs(args);
        String identity = canonical(new JSONArray().put(owner(principal)).put(required(url, "url"))
            .put(required(name, "name")).put(args));
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    /** A source business event may fan out to several distinct webhook envelopes. */
    public static String envelopeEventId(String name, String audience, String recipient, String sourceEventId) {
        return UUID.nameUUIDFromBytes(canonical(new JSONArray().put(name).put(audience).put(recipient).put(sourceEventId))
            .getBytes(StandardCharsets.UTF_8)).toString();
    }
    private long lockStream(Connection c, String audience, String recipient) throws SQLException {
        update(c, "INSERT INTO " + prefix + "_streams(audience,recipient) VALUES(?,?) ON CONFLICT DO NOTHING", audience, recipient);
        try (PreparedStatement p = statement(c, "SELECT head FROM " + prefix + "_streams WHERE audience=? AND recipient=? FOR UPDATE", audience, recipient);
             ResultSet r = p.executeQuery()) { r.next(); return r.getLong(1); }
    }
    private long floor(Connection c, String audience, String recipient) throws SQLException {
        try (PreparedStatement p = statement(c, "SELECT greatest(s.replay_floor,coalesce((SELECT max(j.seq) FROM " + prefix + "_journal j "
            + "WHERE j.audience=s.audience AND j.recipient=s.recipient AND j.activated_at<=clock_timestamp()-interval '7 days'),0)) "
            + "FROM " + prefix + "_streams s WHERE audience=? AND recipient=?", audience, recipient);
             ResultSet r = p.executeQuery()) { r.next(); return r.getLong(1); }
    }

    public String stage(String name, String audience, String recipient, JSONObject data, String eventId, Instant occurredAt) throws SQLException {
        required(name, "name"); required(audience, "audience"); required(recipient, "recipient"); required(eventId, "eventId");
        String json = Objects.requireNonNull(data, "data").toString(); Objects.requireNonNull(occurredAt, "occurredAt");
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_DATA_BYTES) throw new IllegalArgumentException("Event summary exceeds 65536 bytes");
        return transaction(c -> {
            // Serializing stage also avoids FK key-share/activation lock upgrades.
            lockStream(c, audience, recipient);
            String key = UUID.randomUUID().toString();
            update(c, "INSERT INTO " + prefix + "_journal(intent_key,event_id,name,audience,recipient,data,occurred_at) "
                + "VALUES(?,?,?,?,?,?::jsonb,?) ON CONFLICT(event_id,name,audience,recipient) DO NOTHING",
                key, eventId, name, audience, recipient, json, Timestamp.from(occurredAt));
            try (PreparedStatement p = statement(c, "SELECT intent_key,data=?::jsonb AND occurred_at=? AS identical FROM " + prefix + "_journal "
                    + "WHERE event_id=? AND name=? AND audience=? AND recipient=?", json, Timestamp.from(occurredAt),
                    eventId, name, audience, recipient); ResultSet r = p.executeQuery()) {
                r.next(); if (!r.getBoolean(2)) throw new IllegalArgumentException("Conflicting duplicate event identity");
                return r.getString(1);
            }
        });
    }

    public void activate(String intentKey) throws SQLException {
        transaction(c -> {
            String a, recipient;
            try (PreparedStatement p = statement(c, "SELECT audience,recipient FROM " + prefix + "_journal WHERE intent_key=?", intentKey);
                 ResultSet r = p.executeQuery()) { if (!r.next()) throw new IllegalArgumentException("Unknown intent key"); a = r.getString(1); recipient = r.getString(2); }
            long head = lockStream(c, a, recipient);
            int changed = update(c, "UPDATE " + prefix + "_journal SET seq=?,activated_at=clock_timestamp() WHERE intent_key=? AND seq IS NULL", head + 1, intentKey);
            if (changed == 0) return null;
            update(c, "UPDATE " + prefix + "_streams SET head=? WHERE audience=? AND recipient=?", head + 1, a, recipient);
            update(c, "INSERT INTO " + prefix + "_deliveries(id,subscription_id,intent_key,seq) "
                + "SELECT gen_random_uuid(),s.id,j.intent_key,j.seq FROM " + prefix + "_subscriptions s JOIN " + prefix + "_journal j "
                + "ON j.audience=s.audience AND j.recipient=s.recipient AND j.name=s.name AND j.data @> (s.args " + routingKeysSql + ") "
                + "WHERE j.intent_key=? AND s.active AND s.expires_at>clock_timestamp() ON CONFLICT DO NOTHING", intentKey);
            advance(c, a, recipient);
            return null;
        });
    }

    public JSONArray staged(int limit) throws SQLException {
        checkLimit(limit);
        return transaction(c -> {
            JSONArray values = new JSONArray();
            try (PreparedStatement p = statement(c, "SELECT * FROM " + prefix + "_journal WHERE seq IS NULL ORDER BY coalesce(last_checked_at,staged_at),staged_at,intent_key LIMIT ?", limit);
                 ResultSet r = p.executeQuery()) {
                while (r.next()) values.put(new JSONObject().put("intentKey", r.getString("intent_key")).put("name", r.getString("name"))
                    .put("audience", r.getString("audience")).put("recipient", r.getString("recipient"))
                    .put("data", new JSONObject(r.getString("data"))).put("eventId", r.getString("event_id"))
                    .put("occurredAt", r.getTimestamp("occurred_at").toInstant().toString()));
            } return values;
        });
    }

    public void markChecked(String intentKey) throws SQLException {
        transaction(c -> { update(c, "UPDATE " + prefix + "_journal SET last_checked_at=clock_timestamp() WHERE intent_key=? AND seq IS NULL", intentKey); return null; });
    }

    public JSONObject subscribe(JSONObject principal, String name, JSONObject args, String url, String encryptedSecret,
                                long ttlMs, String cursor) throws SQLException {
        validateArgs(args);
        String a = audience(principal), owner = owner(principal), recipient = recipient(principal, args), id = subscriptionId(principal, name, args, url);
        if (ttlMs <= 0 || ttlMs > 7L * 86400000) throw new IllegalArgumentException("TTL must be between 1ms and seven days");
        crypto.decrypt(required(encryptedSecret, "encryptedSecret"));
        Long requested = cursor == null || cursor.isEmpty() ? null : crypto.cursorSequence(cursor, a, recipient);
        return transaction(c -> {
            long head = lockStream(c, a, recipient), floor = floor(c, a, recipient);
            if (requested != null && requested > head) throw new IllegalArgumentException("Cursor exceeds recipient head");
            long start = requested == null ? head : Math.max(requested, floor);
            boolean truncated = requested != null && requested < floor;
            boolean existed = false, wasActive = false;
            String secret = encryptedSecret;
            try (PreparedStatement p = statement(c, "SELECT audience,recipient,ack_seq,secret,active AND expires_at>clock_timestamp() AS live "
                    + "FROM " + prefix + "_subscriptions WHERE id=? FOR UPDATE", id); ResultSet r = p.executeQuery()) {
                if (r.next()) {
                    existed = true; wasActive = r.getBoolean("live");
                    if (!a.equals(r.getString("audience")) || !recipient.equals(r.getString("recipient")))
                        throw new IllegalArgumentException("Subscription identity belongs to another stream");
                    if (wasActive && requested == null) start = r.getLong("ack_seq");
                    if (crypto.decrypt(r.getString("secret")).equals(crypto.decrypt(encryptedSecret))) secret = r.getString("secret");
                }
            }
            // Explicit replay resets old deliveries. Refresh without a cursor preserves pending work.
            if (existed && (!wasActive || requested != null)) update(c, "DELETE FROM " + prefix + "_deliveries WHERE subscription_id=?", id);
            update(c, "INSERT INTO " + prefix + "_subscriptions(id,owner_id,audience,recipient,principal,name,args,url,secret,expires_at,ack_seq) "
                + "VALUES(?,?,?,?,?::jsonb,?,?::jsonb,?,?,clock_timestamp()+(? * interval '1 millisecond'),?) "
                + "ON CONFLICT(id) DO UPDATE SET principal=excluded.principal,active=true,expires_at=excluded.expires_at,ack_seq=excluded.ack_seq, "
                + "previous_secret=CASE WHEN " + prefix + "_subscriptions.secret<>excluded.secret THEN " + prefix + "_subscriptions.secret ELSE " + prefix + "_subscriptions.previous_secret END, "
                + "previous_secret_until=CASE WHEN " + prefix + "_subscriptions.secret<>excluded.secret THEN clock_timestamp()+interval '5 minutes' ELSE " + prefix + "_subscriptions.previous_secret_until END,secret=excluded.secret",
                id, owner, a, recipient, principal.toString(), name, args.toString(), url, secret, ttlMs, start);
            if (requested != null) update(c, "INSERT INTO " + prefix + "_deliveries(id,subscription_id,intent_key,seq) "
                + "SELECT gen_random_uuid(),s.id,j.intent_key,j.seq FROM " + prefix + "_subscriptions s JOIN " + prefix + "_journal j "
                + "ON j.audience=s.audience AND j.recipient=s.recipient AND j.name=s.name AND j.data @> (s.args " + routingKeysSql + ") "
                + "WHERE s.id=? AND j.seq>? AND j.activated_at>clock_timestamp()-interval '7 days' ON CONFLICT DO NOTHING", id, start);
            advance(c, a, recipient);
            try (PreparedStatement p = statement(c, "SELECT expires_at,ack_seq FROM " + prefix + "_subscriptions WHERE id=?", id); ResultSet r = p.executeQuery()) {
                r.next(); return new JSONObject().put("id", id).put("refreshBefore", r.getTimestamp(1).toInstant().toString())
                    .put("cursor", crypto.cursor(a, recipient, r.getLong(2))).put("truncated", truncated);
            }
        });
    }

    public void unsubscribe(JSONObject principal, String name, JSONObject args, String url) throws SQLException {
        validateArgs(args);
        String a = audience(principal), recipient = recipient(principal, args), id = subscriptionId(principal, name, args, url);
        transaction(c -> { lockStream(c, a, recipient); cancel(c, id, a, recipient); return null; });
    }
    public void cancelSubscription(String id) throws SQLException {
        transaction(c -> { String[] stream = subscriptionStream(c, id); if (stream != null) {
            lockStream(c, stream[0], stream[1]); cancel(c, id, stream[0], stream[1]);
        } return null; });
    }
    private String[] subscriptionStream(Connection c, String id) throws SQLException {
        try (PreparedStatement p = statement(c, "SELECT audience,recipient FROM " + prefix + "_subscriptions WHERE id=?", id); ResultSet r = p.executeQuery()) {
            return r.next() ? new String[]{r.getString(1), r.getString(2)} : null;
        }
    }
    private void cancel(Connection c, String id, String a, String recipient) throws SQLException {
        if (update(c, "UPDATE " + prefix + "_subscriptions SET active=false WHERE id=? AND audience=? AND recipient=?", id, a, recipient) > 0)
            update(c, "UPDATE " + prefix + "_deliveries SET status='cancelled',lease=NULL,lease_until=NULL WHERE subscription_id=? AND status IN ('pending','leased','failed')", id);
    }
    private static void checkLimit(int limit) { if (limit < 1 || limit > 1000) throw new IllegalArgumentException("Limit must be 1..1000"); }

    /** Claims last 60s. Event cursors contain the contiguous acknowledged watermark at claim
     * time, so out-of-order webhook success cannot cause replay to skip earlier deliveries. */
    public JSONArray claim(int limit) throws SQLException {
        checkLimit(limit);
        return transaction(c -> {
            JSONArray values = new JSONArray();
            String sql = "WITH candidates AS (SELECT d.id FROM " + prefix + "_deliveries d JOIN " + prefix + "_subscriptions s ON s.id=d.subscription_id "
                + "JOIN " + prefix + "_journal j ON j.intent_key=d.intent_key WHERE s.active AND s.expires_at>clock_timestamp() "
                + "AND j.activated_at>clock_timestamp()-interval '7 days' AND ((d.status='pending' AND d.available_at<=clock_timestamp()) "
                + "OR (d.status='leased' AND d.lease_until<=clock_timestamp())) ORDER BY d.available_at,d.seq,d.id LIMIT ? FOR UPDATE OF d SKIP LOCKED), "
                + "claimed AS (UPDATE " + prefix + "_deliveries d SET status='leased',lease=gen_random_uuid(),lease_until=clock_timestamp()+interval '60 seconds',attempts=d.attempts+1 "
                + "FROM candidates c WHERE d.id=c.id RETURNING d.*) SELECT d.id,d.lease,d.attempts,s.id AS sub_id,s.principal,s.name AS sub_name,s.args,s.url,s.secret, "
                + "CASE WHEN s.previous_secret_until>clock_timestamp() THEN s.previous_secret END AS previous_secret,s.previous_secret_until, "
                + "s.audience,s.recipient,s.ack_seq,j.event_id,j.name,j.occurred_at,j.data FROM claimed d "
                + "JOIN " + prefix + "_subscriptions s ON s.id=d.subscription_id JOIN " + prefix + "_journal j ON j.intent_key=d.intent_key ORDER BY d.seq,d.id";
            try (PreparedStatement p = statement(c, sql, limit); ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    JSONObject sub = new JSONObject().put("id", r.getString("sub_id")).put("principal", new JSONObject(r.getString("principal")))
                        .put("name", r.getString("sub_name")).put("args", new JSONObject(r.getString("args"))).put("url", r.getString("url"))
                        .put("secret", r.getString("secret")).put("previousSecret", nullable(r.getString("previous_secret")))
                        .put("previousSecretUntil", instant(r.getTimestamp("previous_secret_until")));
                    JSONObject event = new JSONObject().put("eventId", envelopeEventId(r.getString("name"), r.getString("audience"),
                            r.getString("recipient"), r.getString("event_id"))).put("name", r.getString("name"))
                        .put("timestamp", r.getTimestamp("occurred_at").toInstant().toString()).put("data", new JSONObject(r.getString("data")))
                        .put("cursor", crypto.cursor(r.getString("audience"), r.getString("recipient"), r.getLong("ack_seq")));
                    values.put(new JSONObject().put("id", r.getString("id")).put("lease", r.getString("lease"))
                        .put("attempts", r.getInt("attempts")).put("subscription", sub).put("event", event));
                }
            } return values;
        });
    }
    private static Object nullable(Object value) { return value == null ? JSONObject.NULL : value; }
    private static Object instant(Timestamp value) { return value == null ? JSONObject.NULL : value.toInstant().toString(); }

    /** Best-effort pre-I/O fence; cancellation can still race after this read. */
    public boolean deliveryActive(String id, String lease) throws SQLException {
        UUID deliveryId = UUID.fromString(id), token = UUID.fromString(lease);
        return transaction(c -> {
            try (PreparedStatement p = statement(c, "SELECT 1 FROM " + prefix + "_deliveries d JOIN " + prefix + "_subscriptions s ON s.id=d.subscription_id "
                    + "JOIN " + prefix + "_journal j ON j.intent_key=d.intent_key WHERE d.id=? AND d.lease=? AND d.status='leased' "
                    + "AND d.lease_until>clock_timestamp() AND s.active AND s.expires_at>clock_timestamp() "
                    + "AND j.activated_at>clock_timestamp()-interval '7 days'", deliveryId, token); ResultSet r = p.executeQuery()) { return r.next(); }
        });
    }

    /** Returns false for stale/expired leases or cancelled/expired subscriptions. */
    public boolean complete(String id, String lease, int httpStatus, long retryDelayMs, String failure) throws SQLException {
        UUID deliveryId = UUID.fromString(id), token = UUID.fromString(lease);
        String status = httpStatus >= 200 && httpStatus < 300 ? "sent" : httpStatus == 410 ? "cancelled"
            : httpStatus == 413 || retryDelayMs < 0 ? "failed" : "pending";
        String summary = "sent".equals(status) || failure == null ? null : failure.substring(0, Math.min(2048, failure.length()));
        return transaction(c -> {
            String sub, a, recipient;
            try (PreparedStatement p = statement(c, "SELECT s.id,s.audience,s.recipient FROM " + prefix + "_deliveries d "
                    + "JOIN " + prefix + "_subscriptions s ON s.id=d.subscription_id WHERE d.id=?", deliveryId); ResultSet r = p.executeQuery()) {
                if (!r.next()) return false; sub = r.getString(1); a = r.getString(2); recipient = r.getString(3);
            }
            lockStream(c, a, recipient);
            // Subscription is locked before delivery: cancellation uses the same lock order.
            try (PreparedStatement p = statement(c, "SELECT active AND expires_at>clock_timestamp() FROM " + prefix + "_subscriptions WHERE id=? FOR UPDATE", sub);
                 ResultSet r = p.executeQuery()) { if (!r.next() || !r.getBoolean(1)) return false; }
            int changed = update(c, "UPDATE " + prefix + "_deliveries SET status=?,http_status=?,failure=?,available_at=clock_timestamp()+(? * interval '1 millisecond'), "
                + "lease=NULL,lease_until=NULL WHERE id=? AND lease=? AND status='leased' AND lease_until>clock_timestamp()",
                status, httpStatus, summary, Math.max(0, retryDelayMs), deliveryId, token);
            if (changed == 0) return false;
            if (httpStatus == 410) cancel(c, sub, a, recipient);
            advance(c, a, recipient); return true;
        });
    }
    private void advance(Connection c, String a, String recipient) throws SQLException {
        update(c, "UPDATE " + prefix + "_subscriptions s SET ack_seq=greatest(s.ack_seq,coalesce((SELECT min(d.seq)-1 FROM " + prefix + "_deliveries d "
            + "WHERE d.subscription_id=s.id AND d.status IN ('pending','leased','failed')),st.head)) FROM " + prefix + "_streams st "
            + "WHERE s.audience=st.audience AND s.recipient=st.recipient AND st.audience=? AND st.recipient=?", a, recipient);
    }
    public JSONObject metrics() throws SQLException {
        return transaction(c -> {
            JSONObject out = new JSONObject();
            for (String status : List.of("pending", "leased", "sent", "failed", "cancelled")) out.put(status, 0L);
            try (PreparedStatement p = statement(c, "SELECT status,count(*) FROM " + prefix + "_deliveries GROUP BY status"); ResultSet r = p.executeQuery()) {
                while (r.next()) out.put(r.getString(1), r.getLong(2));
            }
            try (PreparedStatement p = statement(c, "SELECT (SELECT count(*) FROM " + prefix + "_subscriptions WHERE active AND expires_at>clock_timestamp()), "
                    + "count(*) FILTER(WHERE seq IS NULL),count(*) FILTER(WHERE seq IS NOT NULL) FROM " + prefix + "_journal"); ResultSet r = p.executeQuery()) {
                r.next(); out.put("subscriptions", r.getLong(1)).put("staged", r.getLong(2)).put("active", r.getLong(3));
            }
            try (PreparedStatement p = statement(c, "SELECT coalesce(greatest(0,extract(epoch FROM clock_timestamp()-min(j.activated_at))),0) "
                    + "FROM " + prefix + "_deliveries d JOIN " + prefix + "_journal j ON j.intent_key=d.intent_key "
                    + "JOIN " + prefix + "_subscriptions s ON s.id=d.subscription_id WHERE d.status IN ('pending','leased') "
                    + "AND s.active AND s.expires_at>clock_timestamp()"); ResultSet r = p.executeQuery()) {
                r.next(); out.put("oldestPendingAgeSeconds", r.getDouble(1));
            } return out;
        });
    }

    /** Deletes expired active journal rows and deliveries, clears old rotation secrets,
     * and cancels expired subscriptions. Staged intents remain durable until activation. */
    public int cleanup() throws SQLException {
        return transaction(c -> {
            List<String[]> streams = new ArrayList<>();
            try (PreparedStatement p = statement(c, "SELECT audience,recipient FROM " + prefix + "_streams ORDER BY audience,recipient"); ResultSet r = p.executeQuery()) {
                while (r.next()) streams.add(new String[]{r.getString(1), r.getString(2)});
            }
            int deleted = 0;
            for (String[] stream : streams) {
                String a = stream[0], recipient = stream[1]; lockStream(c, a, recipient);
                update(c, "UPDATE " + prefix + "_streams SET replay_floor=? WHERE audience=? AND recipient=?", floor(c, a, recipient), a, recipient);
                update(c, "UPDATE " + prefix + "_subscriptions SET active=false WHERE audience=? AND recipient=? AND expires_at<=clock_timestamp()", a, recipient);
                update(c, "UPDATE " + prefix + "_deliveries d SET status='cancelled',lease=NULL,lease_until=NULL FROM " + prefix + "_subscriptions s "
                    + "WHERE d.subscription_id=s.id AND s.audience=? AND s.recipient=? AND NOT s.active AND d.status IN ('pending','leased','failed')", a, recipient);
                update(c, "UPDATE " + prefix + "_subscriptions SET previous_secret=NULL,previous_secret_until=NULL WHERE audience=? AND recipient=? "
                    + "AND previous_secret_until<=clock_timestamp()", a, recipient);
                deleted += update(c, "DELETE FROM " + prefix + "_journal WHERE audience=? AND recipient=? AND activated_at<=clock_timestamp()-interval '7 days'", a, recipient);
                advance(c, a, recipient);
            } return deleted;
        });
    }
}

