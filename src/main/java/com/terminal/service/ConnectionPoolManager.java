package com.terminal.service;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数据库连接池
 */
@Slf4j
@Component
public class ConnectionPoolManager {

    @Value("${spring.datasource.hikari.minimum-idle:2}")
    private int minimumIdle;

    @Value("${spring.datasource.hikari.maximum-pool-size:10}")
    private int maximumPoolSize;

    @Value("${spring.datasource.hikari.idle-timeout:300000}")
    private long idleTimeout;

    @Value("${spring.datasource.hikari.connection-timeout:30000}")
    private long connectionTimeout;

    @Value("${spring.datasource.hikari.max-lifetime:1800000}")
    private long maxLifetime;

    // 存储不同数据库配置的连接池
    private final Map<String, HikariDataSource> dataSourceMap = new ConcurrentHashMap<>();

    /**
     * 获取或创建连接池
     */
    public HikariDataSource getDataSource(String dbType, String host, String port,
                                          String database, String username, String password) {
        // 连接池 key 需要区分密码，否则同账号改密后可能继续复用旧连接池。
        String poolKey = String.format(
                "%s_%s_%s_%s_%s_%s",
                dbType, host, port, database, username, encodePasswordFingerprint(password)
        );

        return dataSourceMap.computeIfAbsent(poolKey, key -> {
            log.info("创建数据库连接池: dbType={}, host={}, port={}, database={}, user={}",
                    dbType, host, port, database, username);
            HikariConfig config = new HikariConfig();

            // 设置 JDBC URL
            String jdbcUrl = getJdbcUrl(dbType, host, port, database);
            log.info("JDBC URL: {}", jdbcUrl);
            config.setJdbcUrl(jdbcUrl);
            config.setUsername(username);
            config.setPassword(password);
            config.setDriverClassName(getDriverClass(dbType));

            // 从配置文件读取连接池配置（不再硬编码）
            config.setMinimumIdle(minimumIdle);                    // 最小空闲连接数
            config.setMaximumPoolSize(maximumPoolSize);            // 最大连接数
            config.setIdleTimeout(idleTimeout);                    // 空闲超时：5分钟
            config.setConnectionTimeout(connectionTimeout);        // 连接超时：30秒
            config.setMaxLifetime(maxLifetime);                    // 最大生命周期：30分钟
            config.setConnectionTestQuery("SELECT 1");             // 测试查询
            config.setPoolName("HikariPool-" + poolKey);

            // 性能优化配置
            config.addDataSourceProperty("cachePrepStmts", "true");
            config.addDataSourceProperty("prepStmtCacheSize", "250");
            config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
            config.addDataSourceProperty("useServerPrepStmts", "true");

            try {
                HikariDataSource ds = new HikariDataSource(config);
                log.info("连接池创建成功: {}", poolKey);
                return ds;
            } catch (Exception e) {
                log.error("创建连接池失败: dbType={}, host={}, port={}, database={}, 错误={}",
                        dbType, host, port, database, e.getMessage(), e);
                throw new RuntimeException("创建数据库连接池失败: " + e.getMessage(), e);
            }
        });
    }

    /**
     * 获取连接（从连接池获取）
     */
    public Connection getConnection(String dbType, String host, String port,
                                    String database, String username, String password) throws SQLException {
        try {
            HikariDataSource dataSource = getDataSource(dbType, host, port, database, username, password);
            Connection conn = dataSource.getConnection();
            log.debug("成功获取数据库连接: dbType={}, host={}, port={}, database={}",
                    dbType, host, port, database);
            return conn;
        } catch (SQLException e) {
            log.error("获取数据库连接失败: dbType={}, host={}, port={}, database={}, user={}, SQLState={}, ErrorCode={}, 错误={}",
                    dbType, host, port, database, username, e.getSQLState(), e.getErrorCode(), e.getMessage(), e);
            throw e;
        } catch (RuntimeException e) {
            log.error("获取数据库连接失败(运行时异常): dbType={}, host={}, port={}, database={}, user={}, 错误={}",
                    dbType, host, port, database, username, e.getMessage(), e);
            throw new SQLException("获取数据库连接失败: " + e.getMessage(), e);
        }
    }

    public void closeAllPools() {
        log.info("正在关闭所有数据库连接池...");
        for (Map.Entry<String, HikariDataSource> entry : dataSourceMap.entrySet()) {
            try {
                HikariDataSource dataSource = entry.getValue();
                if (dataSource != null && !dataSource.isClosed()) {
                    dataSource.close();
                    log.info("关闭连接池: {}", entry.getKey());
                }
            } catch (Exception e) {
                log.info("关闭连接池失败: " + entry.getKey() + " - " + e.getMessage());
            }
        }
        dataSourceMap.clear();
        log.info("所有连接池已关闭");
    }

    /**
     * 获取 JDBC URL
     */
    private String getJdbcUrl(String dbType, String host, String port, String database) {
        switch (dbType.toLowerCase()) {
            case "mysql":
                // MySQL 8.x 默认驱动，兼容 MySQL 5.7
                return "jdbc:mysql://" + host + ":" + port + "/" + database
                        + "?useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true"
                        + "&useUnicode=true&characterEncoding=utf-8"
                        + "&zeroDateTimeBehavior=convertToNull"
                        + "&connectTimeout=10000&socketTimeout=60000"
                        + "&useAffectedRows=true"
                        + "&rewriteBatchedStatements=true";
            case "mysql5":
                // MySQL 5.7 专用配置，兼容旧版行为
                return "jdbc:mysql://" + host + ":" + port + "/" + database
                        + "?useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true"
                        + "&useUnicode=true&characterEncoding=utf-8"
                        + "&zeroDateTimeBehavior=convertToNull"
                        + "&connectTimeout=10000&socketTimeout=60000"
                        + "&useAffectedRows=true"
                        + "&useLegacyDatetimeCode=false"
                        + "&tinyInt1isBit=false";
            case "goldendb":
                return "jdbc:goldendb://" + host + ":" + port + "/" + database
                        + "?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true"
                        + "&useUnicode=true&characterEncoding=utf-8";
            case "postgresql":
                return "jdbc:postgresql://" + host + ":" + port + "/" + database;
            case "sqlserver":
                return "jdbc:sqlserver://" + host + ":" + port + ";databaseName=" + database;
            case "h2":
            default:
                return "jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1";
        }
    }

    /**
     * 获取驱动类名
     */
    private String getDriverClass(String dbType) {
        switch (dbType.toLowerCase()) {
            case "mysql":
            case "mysql5":
                return "com.mysql.cj.jdbc.Driver";
            case "goldendb":
                return "com.goldendb.jdbc.Driver";
            case "postgresql":
                return "org.postgresql.Driver";
            case "sqlserver":
                return "com.microsoft.sqlserver.jdbc.SQLServerDriver";
            case "h2":
            default:
                return "org.h2.Driver";
        }
    }

    private String encodePasswordFingerprint(String password) {
        if (password == null) {
            return "null";
        }
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(password.getBytes(StandardCharsets.UTF_8));
    }
}
