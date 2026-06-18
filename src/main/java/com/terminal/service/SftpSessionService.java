package com.terminal.service;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import javax.servlet.http.HttpSession;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统一管理基于 HTTP Session 的 SFTP 连接缓存和生命周期。
 */
@Service
public class SftpSessionService {

    @Value("${sftp.connection-timeout:60000}")
    private int connectionTimeout;

    @Value("${sftp.keep-alive-interval:30}")
    private String keepAliveInterval;

    @Value("${sftp.keep-alive-count-max:10}")
    private String keepAliveCountMax;

    private final Map<String, SftpClient> sessionCache = new ConcurrentHashMap<>();

    public SftpClient getOrCreateClient(HttpSession httpSession, String host, int port,
                                        String username, String password) throws JSchException {
        String key = buildSessionKey(httpSession, host, port, username);

        SftpClient client = sessionCache.get(key);
        if (client != null && client.isAlive()) {
            client.touch();
            return client;
        }

        if (client != null) {
            client.close();
            sessionCache.remove(key);
        }

        SftpClient created = new SftpClient(host, port, username, password, connectionTimeout, keepAliveInterval, keepAliveCountMax);
        sessionCache.put(key, created);
        return created;
    }

    public void disconnectSession(HttpSession httpSession) {
        String sessionId = httpSession.getId();
        sessionCache.entrySet().removeIf(entry -> {
            if (entry.getKey().startsWith(sessionId + "_")) {
                entry.getValue().close();
                return true;
            }
            return false;
        });
    }

    public void cleanupIdleClients(long idleTimeoutMillis) {
        long now = System.currentTimeMillis();
        sessionCache.entrySet().removeIf(entry -> {
            SftpClient client = entry.getValue();
            if (now - client.getLastAccessTime() > idleTimeoutMillis) {
                client.close();
                return true;
            }
            return false;
        });
    }

    @PreDestroy
    public void closeAll() {
        sessionCache.values().forEach(SftpClient::close);
        sessionCache.clear();
    }

    private String buildSessionKey(HttpSession session, String host, int port, String username) {
        return session.getId() + "_" + host + "_" + port + "_" + username;
    }

    public static class SftpClient {
        private final Session session;
        private final ChannelSftp channel;
        private volatile long lastAccessTime;

        public SftpClient(String host, int port, String username, String password,
                          int connectionTimeout, String keepAliveInterval, String keepAliveCountMax) throws JSchException {
            this.lastAccessTime = System.currentTimeMillis();

            JSch jsch = new JSch();
            this.session = jsch.getSession(username, host, port);
            this.session.setPassword(password);
            this.session.setConfig("StrictHostKeyChecking", "no");
            this.session.setConfig("ServerAliveInterval", keepAliveInterval);
            this.session.setConfig("ServerAliveCountMax", keepAliveCountMax);
            this.session.setTimeout(connectionTimeout);
            this.session.connect(connectionTimeout);

            this.channel = (ChannelSftp) this.session.openChannel("sftp");
            this.channel.connect(connectionTimeout);
        }

        public ChannelSftp getChannel() {
            touch();
            return channel;
        }

        public boolean isAlive() {
            return session != null && session.isConnected() && channel != null && channel.isConnected();
        }

        public long getLastAccessTime() {
            return lastAccessTime;
        }

        public void touch() {
            this.lastAccessTime = System.currentTimeMillis();
        }

        public void close() {
            try {
                if (channel != null && channel.isConnected()) {
                    channel.disconnect();
                }
            } catch (Exception ignored) {
            }
            try {
                if (session != null && session.isConnected()) {
                    session.disconnect();
                }
            } catch (Exception ignored) {
            }
        }
    }
}
