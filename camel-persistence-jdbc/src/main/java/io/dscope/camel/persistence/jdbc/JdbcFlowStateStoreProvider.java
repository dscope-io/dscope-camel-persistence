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

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.dscope.camel.persistence.core.FlowStateStore;
import io.dscope.camel.persistence.core.FlowStateStoreProvider;
import io.dscope.camel.persistence.core.PersistenceBackend;
import io.dscope.camel.persistence.core.PersistenceConfiguration;
import javax.sql.DataSource;

public class JdbcFlowStateStoreProvider implements FlowStateStoreProvider {

    @Override
    public PersistenceBackend backend() {
        return PersistenceBackend.JDBC;
    }

    @Override
    public FlowStateStore create(PersistenceConfiguration configuration) {
        DataSource dataSource = null;
        if (configuration.jdbcPoolEnabled()) {
            HikariConfig hikari = new HikariConfig();
            hikari.setPoolName("camel-persistence-jdbc");
            hikari.setJdbcUrl(configuration.jdbcUrl());
            if (!configuration.jdbcUser().isBlank()) {
                hikari.setUsername(configuration.jdbcUser());
                hikari.setPassword(configuration.jdbcPassword());
            }
            hikari.setMaximumPoolSize(Math.max(1, configuration.jdbcPoolMaxSize()));
            hikari.setMinimumIdle(Math.max(0, configuration.jdbcPoolMinIdle()));
            hikari.setConnectionTimeout(Math.max(250L, configuration.jdbcPoolConnectionTimeoutMs()));
            hikari.setIdleTimeout(Math.max(1000L, configuration.jdbcPoolIdleTimeoutMs()));
            hikari.setMaxLifetime(Math.max(30000L, configuration.jdbcPoolMaxLifetimeMs()));
            hikari.setInitializationFailTimeout(-1L);
            hikari.setAutoCommit(true);
            dataSource = new HikariDataSource(hikari);
        }
        return new JdbcFlowStateStore(
            dataSource,
            configuration.jdbcUrl(),
            configuration.jdbcUser(),
            configuration.jdbcPassword(),
            configuration.jdbcSchemaDdlResource()
        );
    }
}
