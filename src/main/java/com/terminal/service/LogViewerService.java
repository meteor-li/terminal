package com.terminal.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 日志查看器服务
 */
@Service
public class LogViewerService {

    @Value("${log.viewer.base-path:/var/log}")
    private String defaultBasePath;

    // 最大读取行数限制（防止 OOM）
    private static final int MAX_READ_LINES = 100000;
    // 单次读取缓冲区大小
    private static final int BUFFER_SIZE = 8192;

    /**
     * 获取日志文件列表
     */
    public List<Map<String, Object>> getLogFiles(String path, String basePath) throws IOException {
        Path targetPath = getSafePath(path, basePath);
        List<Map<String, Object>> result = new ArrayList<>();

        if (targetPath == null) {
            targetPath = Paths.get(defaultBasePath).toAbsolutePath().normalize();
        }

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(targetPath)) {
            for (Path entry : stream) {
                if (shouldHideFromLogViewer(entry)) {
                    continue;
                }
                Map<String, Object> fileInfo = new HashMap<>();
                fileInfo.put("name", entry.getFileName().toString());
                fileInfo.put("path", getRelativePath(entry, basePath));
                fileInfo.put("absolutePath", entry.toString());
                fileInfo.put("isDirectory", Files.isDirectory(entry));

                if (!Files.isDirectory(entry)) {
                    long size = Files.size(entry);
                    fileInfo.put("size", size);
                    fileInfo.put("sizeFormatted", formatSize(size));
                    fileInfo.put("sizeBytes", size);
                    fileInfo.put("lastModified", new Date(Files.getLastModifiedTime(entry).toMillis()));
                    fileInfo.put("isLogFile", isLogFile(entry.toString()));

                    // 大文件标记（超过 50MB）
                    fileInfo.put("isLarge", size > 50 * 1024 * 1024);
                }
                result.add(fileInfo);
            }
        }

        // 排序：目录在前，文件在后
        result.sort((a, b) -> {
            boolean aIsDir = (Boolean) a.get("isDirectory");
            boolean bIsDir = (Boolean) b.get("isDirectory");
            if (aIsDir != bIsDir) return aIsDir ? -1 : 1;
            return ((String) a.get("name")).compareToIgnoreCase((String) b.get("name"));
        });

        return result;
    }

    /**
     * 过滤操作系统自动生成的隐藏元数据文件，避免污染日志目录浏览结果。
     */
    private boolean shouldHideFromLogViewer(Path path) {
        Path fileName = path.getFileName();
        if (fileName == null) {
            return false;
        }
        String name = fileName.toString();
        return ".VolumeIcon.icns".equals(name) || ".DS_Store".equals(name) || name.startsWith("._");
    }

    /**
     * 流式读取日志（支持大文件，使用 RandomAccessFile）
     */
    public Map<String, Object> readLogStream(String filePath, int page, int pageSize,
                                             String keyword, String level, String encoding) throws IOException {
        Path targetPath = Paths.get(filePath).toAbsolutePath().normalize();
        Map<String, Object> result = new HashMap<>();

        if (!Files.exists(targetPath) || Files.isDirectory(targetPath)) {
            throw new IOException("文件不存在");
        }

        long fileSize = Files.size(targetPath);
        String charsetName = (encoding != null && !encoding.isEmpty()) ? encoding : "UTF-8";
        Charset charset = getCharset(charsetName);

        // 大文件警告
        boolean isLargeFile = fileSize > 50 * 1024 * 1024;
        if (isLargeFile) {
            result.put("warning", "文件较大(" + formatSize(fileSize) + ")，仅显示前 " + MAX_READ_LINES + " 行");
        }

        // 使用 RandomAccessFile 从末尾读取（更高效）
        List<Map<String, Object>> lines = new ArrayList<>();
        int totalLines = 0;
        int linesRead = 0;

        try (RandomAccessFile raf = new RandomAccessFile(targetPath.toFile(), "r")) {
            long filePointer = raf.length();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] byteBuffer = new byte[BUFFER_SIZE];

            // 从文件末尾向前读取，收集最后 N 行
            boolean reading = true;
            while (reading && linesRead < MAX_READ_LINES && filePointer > 0) {
                long chunkSize = Math.min(BUFFER_SIZE, filePointer);
                filePointer -= chunkSize;
                raf.seek(filePointer);
                int bytesRead = raf.read(byteBuffer, 0, (int) chunkSize);

                if (bytesRead > 0) {
                    for (int i = bytesRead - 1; i >= 0; i--) {
                        byte b = byteBuffer[i];
                        if (b == '\n') {
                            if (buffer.size() > 0) {
                                byte[] lineBytes = buffer.toByteArray();
                                // 反转字节顺序
                                for (int j = 0; j < lineBytes.length / 2; j++) {
                                    byte temp = lineBytes[j];
                                    lineBytes[j] = lineBytes[lineBytes.length - 1 - j];
                                    lineBytes[lineBytes.length - 1 - j] = temp;
                                }
                                String line = new String(lineBytes, charset);
                                lines.add(0, parseLogLine(line, ++totalLines));
                                buffer.reset();
                                linesRead++;
                                if (linesRead >= MAX_READ_LINES) break;
                            }
                        } else if (b != '\r') {
                            buffer.write(b);
                        }
                    }
                }
            }

            // 处理第一行（没有换行符的情况）
            if (buffer.size() > 0 && linesRead < MAX_READ_LINES) {
                byte[] lineBytes = buffer.toByteArray();
                for (int j = 0; j < lineBytes.length / 2; j++) {
                    byte temp = lineBytes[j];
                    lineBytes[j] = lineBytes[lineBytes.length - 1 - j];
                    lineBytes[lineBytes.length - 1 - j] = temp;
                }
                String line = new String(lineBytes, charset);
                lines.add(0, parseLogLine(line, ++totalLines));
            }
        }

        totalLines = lines.size();

        // 关键词和级别过滤
        Pattern keywordPattern = keyword != null && !keyword.isEmpty()
                ? Pattern.compile(keyword, Pattern.CASE_INSENSITIVE) : null;

        List<Map<String, Object>> filteredLines = new ArrayList<>();
        for (Map<String, Object> lineInfo : lines) {
            String content = (String) lineInfo.get("content");

            if (keywordPattern != null && !keywordPattern.matcher(content).find()) {
                continue;
            }
            if (level != null && !level.isEmpty() && !level.equals("ALL")) {
                if (!content.toUpperCase().contains(level)) {
                    continue;
                }
            }
            filteredLines.add(lineInfo);
        }

        // 分页
        int start = (page - 1) * pageSize;
        int end = Math.min(start + pageSize, filteredLines.size());

        result.put("success", true);
        result.put("total", filteredLines.size());
        result.put("page", page);
        result.put("pageSize", pageSize);
        result.put("totalPages", (int) Math.ceil((double) filteredLines.size() / pageSize));
        result.put("lines", start < filteredLines.size() ? filteredLines.subList(start, end) : new ArrayList<>());
        result.put("fileInfo", getFileInfo(targetPath));
        result.put("currentPath", targetPath.toString());
        result.put("isLargeFile", isLargeFile);
        result.put("maxLines", MAX_READ_LINES);

        return result;
    }

    /**
     * 传统方式读取日志（小文件用）
     */
    public Map<String, Object> readLog(String filePath, int page, int pageSize,
                                       String keyword, String level, String encoding) throws IOException {
        Path targetPath = Paths.get(filePath).toAbsolutePath().normalize();
        long fileSize = Files.size(targetPath);

        // 超过 50MB 的文件使用流式读取
        if (fileSize > 50 * 1024 * 1024) {
            return readLogStream(filePath, page, pageSize, keyword, level, encoding);
        }

        Map<String, Object> result = new HashMap<>();
        String charsetName = (encoding != null && !encoding.isEmpty()) ? encoding : "UTF-8";
        List<String> allLines;

        try {
            allLines = Files.readAllLines(targetPath, Charset.forName(charsetName));
        } catch (Exception e) {
            allLines = Files.readAllLines(targetPath, StandardCharsets.UTF_8);
        }

        List<Map<String, Object>> filteredLines = new ArrayList<>();
        Pattern keywordPattern = keyword != null && !keyword.isEmpty()
                ? Pattern.compile(keyword, Pattern.CASE_INSENSITIVE) : null;

        int lineNum = 0;
        for (String line : allLines) {
            lineNum++;
            if (keywordPattern != null && !keywordPattern.matcher(line).find()) {
                continue;
            }
            if (level != null && !level.isEmpty() && !level.equals("ALL")) {
                if (!line.toUpperCase().contains(level)) {
                    continue;
                }
            }
            filteredLines.add(parseLogLine(line, lineNum));
        }

        int total = filteredLines.size();
        int start = (page - 1) * pageSize;
        int end = Math.min(start + pageSize, total);

        result.put("success", true);
        result.put("total", total);
        result.put("page", page);
        result.put("pageSize", pageSize);
        result.put("totalPages", (int) Math.ceil((double) total / pageSize));
        result.put("lines", start < total ? filteredLines.subList(start, end) : new ArrayList<>());
        result.put("fileInfo", getFileInfo(targetPath));
        result.put("currentPath", targetPath.toString());
        result.put("isLargeFile", false);

        return result;
    }

    /**
     * 解析单行日志
     */
    private Map<String, Object> parseLogLine(String line, int lineNumber) {
        Map<String, Object> lineInfo = new HashMap<>();
        lineInfo.put("lineNumber", lineNumber);
        lineInfo.put("content", line);
        lineInfo.put("level", detectLogLevel(line));
        return lineInfo;
    }

    /**
     * 搜索日志（流式读取）
     */
    public Map<String, Object> searchLog(String filePath, String keyword, int contextLines, String encoding) throws IOException {
        Path targetPath = Paths.get(filePath).toAbsolutePath().normalize();
        Map<String, Object> result = new HashMap<>();
        List<Map<String, Object>> matches = new ArrayList<>();

        String charsetName = (encoding != null && !encoding.isEmpty()) ? encoding : "UTF-8";
        Charset charset = getCharset(charsetName);
        Pattern pattern = Pattern.compile(keyword, Pattern.CASE_INSENSITIVE);

        int lineNumber = 0;
        List<String> recentLines = new ArrayList<>();

        try (Stream<String> stream = Files.lines(targetPath, charset)) {
            Iterator<String> iterator = stream.iterator();
            while (iterator.hasNext()) {
                String line = iterator.next();
                lineNumber++;
                recentLines.add(line);
                if (recentLines.size() > contextLines * 2 + 5) {
                    recentLines.remove(0);
                }

                if (pattern.matcher(line).find()) {
                    Map<String, Object> match = new HashMap<>();
                    match.put("lineNumber", lineNumber);
                    match.put("content", line);
                    match.put("level", detectLogLevel(line));

                    // 添加上下文
                    List<String> context = new ArrayList<>();
                    int start = Math.max(0, recentLines.size() - contextLines * 2);
                    for (int i = start; i < recentLines.size(); i++) {
                        if (i != recentLines.size() - 1) {
                            context.add(recentLines.get(i));
                        }
                    }
                    match.put("context", context);
                    matches.add(match);

                    if (matches.size() > 10000) {
                        result.put("truncated", true);
                        break;
                    }
                }
            }
        }

        result.put("success", true);
        result.put("keyword", keyword);
        result.put("total", matches.size());
        result.put("matches", matches);

        return result;
    }

    /**
     * 获取文件信息
     */
    private Map<String, Object> getFileInfo(Path path) throws IOException {
        Map<String, Object> info = new HashMap<>();
        long size = Files.size(path);
        info.put("name", path.getFileName().toString());
        info.put("size", size);
        info.put("sizeFormatted", formatSize(size));
        info.put("lastModified", new Date(Files.getLastModifiedTime(path).toMillis()));
        info.put("absolutePath", path.toString());
        return info;
    }

    /**
     * 检查路径是否存在
     */
    public boolean checkPath(String path) {
        if (path == null || path.isEmpty()) return false;
        Path targetPath = Paths.get(path);
        return Files.exists(targetPath);
    }

    /**
     * 下载日志文件
     */
    public Path downloadLog(String filePath) throws IOException {
        return Paths.get(filePath).toAbsolutePath().normalize();
    }

    /**
     * 获取安全路径
     */
    private Path getSafePath(String relativePath, String basePath) throws IOException {
        if (relativePath == null || relativePath.isEmpty()) {
            return Paths.get(basePath).toAbsolutePath().normalize();
        }

        Path targetPath = Paths.get(relativePath);
        if (!targetPath.isAbsolute()) {
            targetPath = Paths.get(basePath).resolve(relativePath).toAbsolutePath().normalize();
        }

        return targetPath;
    }

    private String getRelativePath(Path path, String basePath) {
        try {
            Path base = Paths.get(basePath).toAbsolutePath().normalize();
            Path absolute = path.toAbsolutePath().normalize();
            if (absolute.startsWith(base)) {
                return base.relativize(absolute).toString();
            }
        } catch (Exception e) {
            // 忽略
        }
        return path.toString();
    }

    private Charset getCharset(String charsetName) {
        try {
            return Charset.forName(charsetName);
        } catch (Exception e) {
            return StandardCharsets.UTF_8;
        }
    }

    private String detectLogLevel(String line) {
        String upper = line.toUpperCase();
        if (upper.contains("ERROR") || upper.contains("EXCEPTION") || upper.contains("FAILED")) return "ERROR";
        if (upper.contains("WARN") || upper.contains("WARNING")) return "WARN";
        if (upper.contains("INFO")) return "INFO";
        if (upper.contains("DEBUG")) return "DEBUG";
        return "INFO";
    }

    private boolean isLogFile(String filename) {
        String lower = filename.toLowerCase();
        return lower.endsWith(".log") || lower.endsWith(".out") ||
                lower.endsWith(".txt") || filename.contains("log");
    }

    private String formatSize(long size) {
        if (size < 1024) return size + " B";
        int z = (63 - Long.numberOfLeadingZeros(size)) / 10;
        return String.format("%.1f %sB", (double) size / (1L << (z * 10)), " KMGTPE".charAt(z));
    }
}
