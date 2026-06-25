package com.terminal.controller;

import com.jcraft.jsch.*;
import com.terminal.service.SftpFileService;
import com.terminal.service.SftpSessionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.PostConstruct;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
@Slf4j()
@RestController
@RequestMapping("/api/sftp")
@CrossOrigin(origins = "*")
public class SFTPController {

    private static final long SESSION_IDLE_TIMEOUT_MS = 30 * 60 * 1000L;

    // ========== 从配置文件读取 ==========
    @Value("${sftp.chunk-size:2097152}")
    private int CHUNK_SIZE;                    // 2MB 默认

    @Value("${sftp.connection-timeout:60000}")
    private int connectionTimeout;            // 仅用于配置展示

    @Value("${sftp.keep-alive-interval:30}")
    private String keepAliveInterval;         // 仅用于配置展示

    @Value("${sftp.keep-alive-count-max:10}")
    private String keepAliveCountMax;         // 仅用于配置展示

    @Value("${sftp.temp-dir:${java.io.tmpdir}/sftp_temp}")
    private String tempDir;

    @Autowired
    private SftpSessionService sftpSessionService;

    @Autowired
    private SftpFileService sftpFileService;

    /**
     * 统一收口连接参数，避免每个接口重复解析 host/port/账号。
     */
    private SftpSessionService.SftpClient getClient(Map<String, String> request, HttpSession httpSession) throws JSchException {
        String host = request.get("host");
        int port = Integer.parseInt(request.getOrDefault("port", "22"));
        String username = request.get("username");
        String password = request.get("password");
        return sftpSessionService.getOrCreateClient(httpSession, host, port, username, password);
    }

    // 空闲连接清理线程（30分钟无活动自动关闭）
    @PostConstruct
    public void startCleanerThread() {
        Thread cleaner = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(60000);
                    sftpSessionService.cleanupIdleClients(SESSION_IDLE_TIMEOUT_MS);
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        cleaner.setDaemon(true);
        cleaner.start();
    }

    // ========== 获取配置信息 ==========
    @GetMapping("/config")
    public Map<String, Object> getConfig() {
        Map<String, Object> config = new HashMap<>();
        config.put("chunkSize", CHUNK_SIZE);
        config.put("chunkSizeMB", CHUNK_SIZE / 1024 / 1024 + "MB");
        config.put("connectionTimeout", connectionTimeout);
        config.put("keepAliveInterval", keepAliveInterval);
        config.put("keepAliveCountMax", keepAliveCountMax);
        config.put("tempDir", tempDir);
        return config;
    }

    // ========== 连接管理 ==========
    @PostMapping("/connect")
    public Map<String, Object> connect(@RequestBody Map<String, String> request, HttpSession httpSession) {
        Map<String, Object> result = new HashMap<>();
        try {
            SftpSessionService.SftpClient client = getClient(request, httpSession);
            client.getChannel().cd("/");

            // 确保临时目录存在
            ensureTempDir();

            result.put("success", true);
            result.put("message", "连接成功");
            result.put("tempDir", tempDir);
            result.put("chunkSize", CHUNK_SIZE / 1024 / 1024 + "MB");
        } catch (Exception e) {
            log.error("connect e:{}",e);
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    private void ensureTempDir() throws IOException {
        Path tempPath = Paths.get(tempDir);
        if (!Files.exists(tempPath)) {
            Files.createDirectories(tempPath);
        }
    }

    @PostMapping("/disconnect")
    public Map<String, Object> disconnect(HttpSession httpSession) {
        sftpSessionService.disconnectSession(httpSession);
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        return result;
    }

    // ========== 文件列表 ==========
    @PostMapping("/list")
    public Map<String, Object> listFiles(@RequestBody Map<String, String> request, HttpSession httpSession) {
        Map<String, Object> result = new HashMap<>();
        try {
            String path = request.getOrDefault("path", "/");

            SftpSessionService.SftpClient client = getClient(request, httpSession);
            List<Map<String, Object>> fileList = sftpFileService.listFiles(client.getChannel(), path);

            result.put("success", true);
            result.put("data", fileList);
            result.put("currentPath", path);
        } catch (Exception e) {
            log.error("list e:{}",e);
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    // ========== 下载接口（支持普通下载和分块下载） ==========
    @PostMapping("/download")
    public void downloadFile(@RequestBody Map<String, String> request,
                             HttpServletResponse response,
                             HttpSession httpSession) {

        InputStream inputStream = null;
        OutputStream outputStream = null;

        try {
            String remotePath = request.get("path");
            String fileName = remotePath.substring(remotePath.lastIndexOf("/") + 1);
            String range = request.get("range");

            SftpSessionService.SftpClient client = getClient(request, httpSession);
            ChannelSftp channel = client.getChannel();

            SftpATTRS attrs = channel.stat(remotePath);
            long fileSize = attrs.getSize();

            response.setContentType("application/octet-stream");
            response.setHeader("Content-Disposition", "attachment; filename=\"" +
                    new String(fileName.getBytes("UTF-8"), "ISO-8859-1") + "\"");

            if (range != null && range.startsWith("bytes=")) {
                // 分块下载
                String rangeValue = range.substring(6);
                String[] parts = rangeValue.split("-");
                long startByte = Long.parseLong(parts[0]);
                long endByte = (parts.length > 1 && !parts[1].isEmpty())
                        ? Long.parseLong(parts[1]) : fileSize - 1;

                response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
                response.setHeader("Content-Range", "bytes " + startByte + "-" + endByte + "/" + fileSize);
                response.setHeader("Content-Length", String.valueOf(endByte - startByte + 1));

                outputStream = response.getOutputStream();
                inputStream = channel.get(remotePath);

                long skipped = inputStream.skip(startByte);
                if (skipped != startByte) {
                    throw new IOException("无法跳转到指定位置");
                }

                byte[] buffer = new byte[CHUNK_SIZE];
                int bytesRead;
                long remaining = endByte - startByte + 1;

                while (remaining > 0 && (bytesRead = inputStream.read(buffer, 0, (int) Math.min(buffer.length, remaining))) != -1) {
                    outputStream.write(buffer, 0, bytesRead);
                    outputStream.flush();
                    remaining -= bytesRead;
                }

            } else {
                // 普通下载
                response.setHeader("Content-Length", String.valueOf(fileSize));

                outputStream = response.getOutputStream();
                inputStream = channel.get(remotePath);

                byte[] buffer = new byte[CHUNK_SIZE];
                int bytesRead;
                while ((bytesRead = inputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, bytesRead);
                    outputStream.flush();
                }
            }

            outputStream.flush();

        } catch (Exception e) {
            log.error("download e:{}",e);
            response.setStatus(500);
            try {
                response.getWriter().write("{\"success\":false,\"message\":\"" + e.getMessage() + "\"}");
            } catch (IOException ex) { }
        } finally {
            try { if (inputStream != null) inputStream.close(); } catch (Exception e) {}
            try { if (outputStream != null) outputStream.close(); } catch (Exception e) {}
        }
    }

    // ========== 上传文件 ==========
    @PostMapping("/upload")
    public Map<String, Object> uploadFile(@RequestParam("file") MultipartFile file,
                                          @RequestParam("host") String host,
                                          @RequestParam(value = "port", defaultValue = "22") int port,
                                          @RequestParam("username") String username,
                                          @RequestParam("password") String password,
                                          @RequestParam("path") String remotePath,
                                          HttpSession httpSession) {
        Map<String, Object> result = new HashMap<>();
        OutputStream outputStream = null;
        InputStream inputStream = null;

        try {
            Map<String, String> connectRequest = new HashMap<>();
            connectRequest.put("host", host);
            connectRequest.put("port", String.valueOf(port));
            connectRequest.put("username", username);
            connectRequest.put("password", password);

            SftpSessionService.SftpClient client = getClient(connectRequest, httpSession);
            ChannelSftp channel = client.getChannel();

            sftpFileService.ensureDirectoryExists(channel, remotePath);

            String fullPath = remotePath.endsWith("/") ? remotePath + file.getOriginalFilename()
                    : remotePath + "/" + file.getOriginalFilename();

            outputStream = channel.put(fullPath, ChannelSftp.OVERWRITE);
            inputStream = file.getInputStream();

            byte[] buffer = new byte[CHUNK_SIZE];
            int bytesRead;
            while ((bytesRead = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, bytesRead);
                outputStream.flush();
            }

            result.put("success", true);
            result.put("message", "上传成功");
            result.put("fileName", file.getOriginalFilename());

        } catch (Exception e) {
            log.error("upload e:{}",e);
            result.put("success", false);
            result.put("message", e.getMessage());
        } finally {
            try { if (outputStream != null) outputStream.close(); } catch (Exception e) {}
            try { if (inputStream != null) inputStream.close(); } catch (Exception e) {}
        }
        return result;
    }

    // ========== 删除文件 ==========
    @PostMapping("/delete")
    public Map<String, Object> deleteFile(@RequestBody Map<String, String> request, HttpSession httpSession) {
        Map<String, Object> result = new HashMap<>();
        try {
            String path = request.get("path");
            boolean isDirectory = Boolean.parseBoolean(request.get("isDirectory"));

            SftpSessionService.SftpClient client = getClient(request, httpSession);
            ChannelSftp channel = client.getChannel();

            if (isDirectory) {
                sftpFileService.deleteDirectory(channel, path);
            } else {
                channel.rm(path);
            }

            result.put("success", true);
            result.put("message", "删除成功");
        } catch (Exception e) {
            log.error("delete e:{}",e);
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    // ========== 重命名 ==========
    @PostMapping("/rename")
    public Map<String, Object> renameFile(@RequestBody Map<String, String> request, HttpSession httpSession) {
        Map<String, Object> result = new HashMap<>();
        try {
            String oldPath = request.get("oldPath");
            String newPath = request.get("newPath");

            SftpSessionService.SftpClient client = getClient(request, httpSession);
            sftpFileService.rename(client.getChannel(), oldPath, newPath);

            result.put("success", true);
            result.put("message", "重命名成功");
        } catch (Exception e) {
            log.error("rename e:{}",e);
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    // ========== 创建目录 ==========
    @PostMapping("/mkdir")
    public Map<String, Object> createDirectory(@RequestBody Map<String, String> request, HttpSession httpSession) {
        Map<String, Object> result = new HashMap<>();
        try {
            String path = request.get("path");
            String dirName = request.get("dirName");

            String fullPath = path.endsWith("/") ? path + dirName : path + "/" + dirName;

            SftpSessionService.SftpClient client = getClient(request, httpSession);
            sftpFileService.createDirectory(client.getChannel(), fullPath);

            result.put("success", true);
            result.put("message", "目录创建成功");
        } catch (Exception e) {
            log.error("mkdir e:{}",e);
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }
}
