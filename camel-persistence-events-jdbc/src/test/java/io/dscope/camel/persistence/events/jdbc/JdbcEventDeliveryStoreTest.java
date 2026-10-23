package io.dscope.camel.persistence.events.jdbc;

import java.util.Map;
import java.util.Set;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JdbcEventDeliveryStoreTest {
    private final JdbcEventDeliveryStore.SecretCodec codec=new JdbcEventDeliveryStore.SecretCodec() {
        public String decrypt(String value){return value;}
        public String cursor(String stream,String recipient,long seq){return "test-only";}
        public long cursorSequence(String value,String stream,String recipient){return 0;}
    };
    @Test void rejectsUnsafeIdentifiersAndUnknownStreamsBeforeOpeningConnection() {
        assertThrows(IllegalArgumentException.class,()->new JdbcEventDeliveryStore(codec,()->{throw new AssertionError();},
            "tables;drop",Map.of("workspace","workspaceId"),Set.of()));
        assertThrows(IllegalArgumentException.class,()->new JdbcEventDeliveryStore(codec,()->{throw new AssertionError();},
            "events",Map.of("workspace","bad'field"),Set.of()));
        var store=new JdbcEventDeliveryStore(codec,()->{throw new AssertionError();},"events",Map.of("workspace","workspaceId"),Set.of("topic"));
        var principal=new JSONObject().put("id","owner").put("kind","test").put("audience","other");
        assertThrows(IllegalArgumentException.class,()->store.subscribe(principal,"updated",new JSONObject().put("workspaceId","a"),"https://example.test","secret",1000,null));
    }
    @Test void identitiesAreCanonicalAndFanoutEnvelopeIdsAreDistinct() {
        var principal=new JSONObject().put("id","owner");
        var first=new JSONObject().put("workspaceId","a").put("topic","updates");
        var second=new JSONObject().put("topic","updates").put("workspaceId","a");
        assertEquals(JdbcEventDeliveryStore.subscriptionId(principal,"updated",first,"https://example.test"),
            JdbcEventDeliveryStore.subscriptionId(principal,"updated",second,"https://example.test"));
        assertNotEquals(JdbcEventDeliveryStore.envelopeEventId("updated","workspace","a","source"),
            JdbcEventDeliveryStore.envelopeEventId("updated","workspace","b","source"));
    }
}
