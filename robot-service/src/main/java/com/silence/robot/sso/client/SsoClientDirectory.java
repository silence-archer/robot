package com.silence.robot.sso.client;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 基于标准 JDBC 表的 SSO 客户端查询入口。
 */
@Component
public class SsoClientDirectory {

    private final JdbcTemplate ssoJdbcTemplate;

    private final RegisteredClientRepository registeredClientRepository;

    public SsoClientDirectory(@Qualifier("ssoJdbcTemplate") JdbcTemplate ssoJdbcTemplate,
            RegisteredClientRepository registeredClientRepository) {
        this.ssoJdbcTemplate = ssoJdbcTemplate;
        this.registeredClientRepository = registeredClientRepository;
    }

    public List<RegisteredClient> findAll() {
        List<String> ids = ssoJdbcTemplate.queryForList("SELECT id FROM oauth2_registered_client", String.class);
        List<RegisteredClient> clients = new ArrayList<>(ids.size());
        for (String id : ids) {
            RegisteredClient client = registeredClientRepository.findById(id);
            if (client != null) {
                clients.add(client);
            }
        }
        return clients;
    }

    public Optional<RegisteredClient> findByClientId(String clientId) {
        return Optional.ofNullable(registeredClientRepository.findByClientId(clientId));
    }
}
