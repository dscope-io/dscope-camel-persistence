package io.dscope.camel.persistence.core;

/** Internal cache extension used to replace a cache entry atomically from a durable state. */
public interface CacheStateStore extends FlowStateStore {

    void replaceState(RehydratedState state);
}
