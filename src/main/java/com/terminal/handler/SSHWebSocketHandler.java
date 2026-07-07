package com.terminal.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jcraft.jsch.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class SSHWebSocketHandler extends TextWebSocketHandler {

    private static final Logger logger = LoggerFactory.getLogger(SSHWebSocketHandler.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Value("${ssh.connection-timeout:${sftp.connection-timeout:60000}}")
    private int connectionTimeout;

    private final Map<String, Session> sshSessions = new ConcurrentHashMap<>();
    private final Map<String, ChannelShell> channels = new ConcurrentHashMap<>();
    private final Map<String, OutputStream> outputs = new ConcurrentHashMap<>();
    private final Map<String, Thread> readers = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        logger.info("SSH WebSocket连接建立: {}", session.getId());
        session.sendMessage(new TextMessage("\r\n\u001b[36m[系统] WebSocket 已建立，正在等待 SSH 连接参数...\u001b[0m\r\n"));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        ChannelShell channel = channels.get(session.getId());
        OutputStream out = outputs.get(session.getId());
        String payload = message.getPayload();

        if (payload != null && payload.startsWith("__CONNECT__:")) {
            connectSshSession(session, payload.substring("__CONNECT__:".length()));
            return;
        }

        if ("__DISCONNECT__".equals(payload)) {
            if (session.isOpen()) {
                session.sendMessage(new TextMessage("\r\n\u001b[33m[系统] 正在断开 SSH 连接...\u001b[0m\r\n"));
                session.close(CloseStatus.NORMAL);
            }
            return;
        }

        if (out != null && channel != null) {
            if (payload != null && payload.startsWith("__RESIZE__:")) {
                handleResize(channel, payload);
                return;
            }

            out.write(payload.getBytes(StandardCharsets.UTF_8));
            out.flush();

            if (payload.trim().equals("exit") || payload.trim().equals("exit\r")) {
                Thread.sleep(500);
                session.close();
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        logger.info("SSH WebSocket连接关闭: {}", session.getId());

        OutputStream out = outputs.remove(session.getId());
        if (out != null) {
            try { out.close(); } catch (Exception e) {}
        }

        ChannelShell channel = channels.remove(session.getId());
        if (channel != null) {
            try { channel.disconnect(); } catch (Exception e) {}
        }

        Session sshSession = sshSessions.remove(session.getId());
        if (sshSession != null) {
            try { sshSession.disconnect(); } catch (Exception e) {}
        }

        Thread reader = readers.remove(session.getId());
        if (reader != null) {
            try { reader.interrupt(); } catch (Exception e) {}
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        logger.error("SSH WebSocket传输错误: {}", exception.getMessage());
        if (session.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR);
        }
    }

    private int parsePositiveInt(String value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value);
            return parsed > 0 ? parsed : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private void handleResize(ChannelShell channel, String payload) {
        String[] parts = payload.split(":");
        if (parts.length != 3) {
            return;
        }

        int cols = parsePositiveInt(parts[1], -1);
        int rows = parsePositiveInt(parts[2], -1);
        if (cols <= 0 || rows <= 0) {
            return;
        }

        channel.setPtySize(cols, rows, cols * 8, rows * 16);
    }

    private void connectSshSession(WebSocketSession session, String jsonPayload) throws Exception {
        if (channels.containsKey(session.getId())) {
            // 同一个 WebSocket 只允许绑定一个 SSH 会话，避免状态串线。
            session.sendMessage(new TextMessage("\r\n\u001b[33m[系统] 当前连接已建立 SSH 会话，请先断开后再重连\u001b[0m\r\n"));
            return;
        }

        Map<String, String> params = parseConnectPayload(jsonPayload);
        String host = params.get("host");
        int port = parsePositiveInt(params.get("port"), 22);
        String username = params.get("username");
        String password = params.get("password");
        int cols = parsePositiveInt(params.get("cols"), 120);
        int rows = parsePositiveInt(params.get("rows"), 30);

        if (host == null || username == null || password == null) {
            session.sendMessage(new TextMessage("\r\n\u001b[31m[错误] 缺少连接参数: host, username, password\u001b[0m\r\n"));
            session.close();
            return;
        }

        try {
            JSch jsch = new JSch();
            Session sshSession = jsch.getSession(username, host, port);
            sshSession.setPassword(password);
            sshSession.setConfig("StrictHostKeyChecking", "no");
            sshSession.setConfig("ServerAliveInterval", "30");
            sshSession.setConfig("ServerAliveCountMax", "10");
            sshSession.setTimeout(connectionTimeout);
            sshSession.connect(connectionTimeout);

            ChannelShell channel = (ChannelShell) sshSession.openChannel("shell");
            channel.setPty(true);
            channel.setPtyType("xterm-256color", cols, rows, cols * 8, rows * 16);
            channel.setPtySize(cols, rows, cols * 8, rows * 16);
            channel.connect(connectionTimeout);

            InputStream in = channel.getInputStream();
            OutputStream out = channel.getOutputStream();

            sshSessions.put(session.getId(), sshSession);
            channels.put(session.getId(), channel);
            outputs.put(session.getId(), out);

            session.sendMessage(new TextMessage("\r\n\u001b[32m╔══════════════════════════════════════════════════════╗\u001b[0m\r\n"));
            session.sendMessage(new TextMessage("\u001b[32m║              SSH 连接成功                            ║\u001b[0m\r\n"));
            session.sendMessage(new TextMessage("\u001b[32m╠══════════════════════════════════════════════════════╣\u001b[0m\r\n"));
            session.sendMessage(new TextMessage("\u001b[32m║  主机: " + padRight(host, 36) + "║\u001b[0m\r\n"));
            session.sendMessage(new TextMessage("\u001b[32m║  用户: " + padRight(username, 36) + "║\u001b[0m\r\n"));
            session.sendMessage(new TextMessage("\u001b[32m╚══════════════════════════════════════════════════════╝\u001b[0m\r\n"));

            // 使用显式 export，避免远端 SSH 服务忽略环境变量透传。
            out.write("export TERM=xterm-256color\n".getBytes(StandardCharsets.UTF_8));
            out.write("export LESS=-R\n".getBytes(StandardCharsets.UTF_8));
            out.write("export LESSCHARSET=utf-8\n".getBytes(StandardCharsets.UTF_8));
            out.write("export LANG=en_US.UTF-8\n".getBytes(StandardCharsets.UTF_8));
            out.write("export LC_ALL=en_US.UTF-8\n".getBytes(StandardCharsets.UTF_8));
            out.flush();

            session.sendMessage(new TextMessage("\r\n\u001b[36m提示: 输入 exit 断开连接 | less 搜索已优化\u001b[0m\r\n\r\n"));

            Thread readThread = new Thread(() -> {
                byte[] buffer = new byte[1024];
                int len;
                try {
                    while ((len = in.read(buffer)) != -1) {
                        if (session.isOpen()) {
                            String output = new String(buffer, 0, len, StandardCharsets.UTF_8);
                            session.sendMessage(new TextMessage(output));
                        }
                    }
                    notifyRemoteClosed(session, "SSH 会话已结束");
                } catch (Exception e) {
                    notifyRemoteClosed(session, "连接已断开: " + e.getMessage());
                }
            });
            readThread.setDaemon(true);
            readThread.start();
            readers.put(session.getId(), readThread);

            Thread watchThread = new Thread(() -> {
                try {
                    while (!Thread.currentThread().isInterrupted() && session.isOpen()) {
                        if (!sshSession.isConnected() || channel.isClosed() || channel.isEOF()) {
                            notifyRemoteClosed(session, "SSH 连接已断开");
                            break;
                        }
                        Thread.sleep(1000L);
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } catch (Exception e) {
                    notifyRemoteClosed(session, "SSH 连接状态异常: " + e.getMessage());
                }
            });
            watchThread.setDaemon(true);
            watchThread.start();

        } catch (JSchException e) {
            logger.error("SSH连接失败: {}", e.getMessage());
            session.sendMessage(new TextMessage("\r\n\u001b[31m✗ SSH 连接失败: " + e.getMessage() + "\u001b[0m\r\n"));
            session.close();
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> parseConnectPayload(String jsonPayload) throws Exception {
        Map<String, Object> raw = OBJECT_MAPPER.readValue(jsonPayload, HashMap.class);
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            result.put(entry.getKey(), entry.getValue() == null ? null : String.valueOf(entry.getValue()));
        }
        return result;
    }

    private String padRight(String str, int length) {
        if (str == null) str = "";
        if (str.length() >= length) {
            return str.substring(0, length);
        }
        StringBuilder sb = new StringBuilder(str);
        while (sb.length() < length) {
            sb.append(" ");
        }
        return sb.toString();
    }

    private void notifyRemoteClosed(WebSocketSession session, String message) {
        if (session.isOpen()) {
            try {
                session.sendMessage(new TextMessage("\r\n\u001b[31m" + message + "\u001b[0m\r\n"));
            } catch (Exception ignored) {
            }
        }

        try {
            if (session.isOpen()) {
                session.close(CloseStatus.NORMAL);
            }
        } catch (Exception ignored) {
        }
    }
}
