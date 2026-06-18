package com.terminal.handler;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;
import lombok.SneakyThrows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class TerminalWebSocketHandler extends TextWebSocketHandler {

    private static final Logger logger = LoggerFactory.getLogger(TerminalWebSocketHandler.class);

    private final Map<String, PtyProcess> sessionProcesses = new ConcurrentHashMap<>();
    private final Map<String, PrintWriter> sessionWriters = new ConcurrentHashMap<>();
    private final Map<String, Thread> sessionReaders = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        logger.info("WebSocket连接建立: {}", session.getId());

        try {
            Map<String, String> params = parseQueryParams(session);
            int cols = parsePositiveInt(params.get("cols"), 120);
            int rows = parsePositiveInt(params.get("rows"), 30);

            String os = System.getProperty("os.name").toLowerCase();
            String[] command = os.contains("win")
                    ? new String[]{"cmd.exe"}
                    : new String[]{"/bin/bash", "-il"};

            Map<String, String> env = new HashMap<>(System.getenv());
            env.put("TERM", "xterm-256color");
            env.put("LESS", "-R");
            env.put("LESSCHARSET", "utf-8");
            env.put("LANG", "en_US.UTF-8");
            env.put("LC_ALL", "en_US.UTF-8");

            PtyProcessBuilder processBuilder = new PtyProcessBuilder(command)
                    .setEnvironment(env)
                    .setInitialColumns(cols)
                    .setInitialRows(rows)
                    .setConsole(false)
                    .setRedirectErrorStream(true);

            PtyProcess process = processBuilder.start();
            sessionProcesses.put(session.getId(), process);

            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));
            PrintWriter writer = new PrintWriter(new OutputStreamWriter(process.getOutputStream(), "UTF-8"), true);
            sessionWriters.put(session.getId(), writer);

            session.sendMessage(new TextMessage("\r\n\u001b[32m✓ 已连接到 Linux 终端\u001b[0m\r\n"));

            Thread readThread = new Thread(() -> {
                char[] buffer = new char[8192];
                int len;
                try {
                    while ((len = reader.read(buffer)) != -1) {
                        if (session.isOpen()) {
                            String output = new String(buffer, 0, len);
                            session.sendMessage(new TextMessage(output));
                        }
                    }
                } catch (Exception e) {
                    if (!e.getMessage().contains("closed")) {
                        logger.error("读取进程输出错误: {}", e.getMessage());
                    }
                }
            });
            readThread.setDaemon(true);
            readThread.start();
            sessionReaders.put(session.getId(), readThread);

        } catch (Exception e) {
            logger.error("启动终端失败: {}", e.getMessage());
            session.sendMessage(new TextMessage("\r\n\u001b[31m启动终端失败: " + e.getMessage() + "\u001b[0m\r\n"));
            session.close();
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        PrintWriter writer = sessionWriters.get(session.getId());
        if (writer != null) {
            String payload = message.getPayload();
            if (payload != null && payload.startsWith("__RESIZE__:")) {
                handleResize(session, payload);
            } else {
                writer.write(payload);
                writer.flush();
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        logger.info("WebSocket连接关闭: {}", session.getId());

        PrintWriter writer = sessionWriters.remove(session.getId());
        if (writer != null) writer.close();

        PtyProcess process = sessionProcesses.remove(session.getId());
        if (process != null && process.isAlive()) process.destroyForcibly();

        Thread readerThread = sessionReaders.remove(session.getId());
        if (readerThread != null && readerThread.isAlive()) readerThread.interrupt();
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        logger.error("WebSocket传输错误: {}", exception.getMessage());
        if (session.isOpen()) session.close(CloseStatus.SERVER_ERROR);
    }

    @SneakyThrows
    private Map<String, String> parseQueryParams(WebSocketSession session) {
        Map<String, String> params = new HashMap<>();
        if (session.getUri() == null || session.getUri().getQuery() == null) {
            return params;
        }

        String query = session.getUri().getQuery();
        for (String pair : query.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) {
                params.put(
                        URLDecoder.decode(kv[0], StandardCharsets.UTF_8.name()),
                        URLDecoder.decode(kv[1], StandardCharsets.UTF_8.name())
                );
            }
        }
        return params;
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

    private void handleResize(WebSocketSession session, String payload) {
        String[] parts = payload.split(":");
        if (parts.length != 3) {
            return;
        }

        int cols = parsePositiveInt(parts[1], -1);
        int rows = parsePositiveInt(parts[2], -1);
        if (cols <= 0 || rows <= 0) {
            return;
        }

        PtyProcess process = sessionProcesses.get(session.getId());
        if (process != null) {
            process.setWinSize(new WinSize(cols, rows));
        }
    }
}
