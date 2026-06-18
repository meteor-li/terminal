package com.terminal.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 文件服务器管理服务
 */
@Service
@Slf4j
public class FileService {

    @Value("${file.storage.path:./uploads}")
    private String baseStoragePath;

    private Path getBasePath() {
        return Paths.get(baseStoragePath).toAbsolutePath().normalize();
    }

    /**
     * 统一把前端传来的 /、foo/、/foo/bar 规整成服务内部使用的相对路径。
     */
    public String normalizeClientPath(String relativePath) {
        if (StringUtils.isBlank(relativePath)) {
            return "";
        }

        String normalized = relativePath.trim().replace('\\', '/');
        if ("/".equals(normalized)) {
            return "";
        }

        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    /**
     * 获取文件列表
     */
    public List<Map<String, Object>> listFiles(String relativePath) throws IOException {
        Path targetPath = getSafePath(relativePath);
        List<Map<String, Object>> result = new ArrayList<>();

        if (!Files.exists(targetPath)) {
            Files.createDirectories(targetPath);
        }

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(targetPath)) {
            for (Path path : stream) {
                if (shouldHideFromFileManager(path)) {
                    continue;
                }
                try {
                    Map<String, Object> fileInfo = new HashMap<>();
                    BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);

                    fileInfo.put("name", path.getFileName().toString());
                    fileInfo.put("path", getRelativePath(path));
                    fileInfo.put("isDirectory", Files.isDirectory(path));
                    fileInfo.put("size", attrs.size());
                    fileInfo.put("sizeFormatted", formatFileSize(attrs.size()));
                    fileInfo.put("lastModified", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(attrs.lastModifiedTime().toMillis())));

                    if (Files.isDirectory(path)) {
                        try (DirectoryStream<Path> subStream = Files.newDirectoryStream(path)) {
                            long fileCount = 0;
                            long folderCount = 0;
                            for (Path subPath : subStream) {
                                if (Files.isDirectory(subPath)) {
                                    folderCount++;
                                } else {
                                    fileCount++;
                                }
                            }
                            fileInfo.put("fileCount", fileCount);
                            fileInfo.put("folderCount", folderCount);
                        }
                    } else {
                        String extension = getFileExtension(path.getFileName().toString());
                        fileInfo.put("extension", extension);
                    }

                    result.add(fileInfo);
                } catch (Exception e) {
                    // 根目录下可能存在系统保护文件，单个条目失败时直接跳过，避免整个列表不可用。
                    log.warn("跳过无法读取的文件条目: {}", path, e);
                }
            }
        }

        // 排序：目录在前，文件在后
        result.sort((a, b) -> {
            if (a.get("isDirectory").equals(b.get("isDirectory"))) {
                return ((String) a.get("name")).compareToIgnoreCase((String) b.get("name"));
            }
            return (Boolean) a.get("isDirectory") ? -1 : 1;
        });

        return result;
    }

    /**
     * 文件页偶尔会把文件路径误当成目录路径传回来，这里统一回退到父目录，避免页面直接炸掉。
     */
    public String normalizeDirectoryPath(String relativePath) throws IOException {
        String normalizedPath = normalizeClientPath(relativePath);
        Path targetPath = getSafePath(normalizedPath);
        if (Files.exists(targetPath) && !Files.isDirectory(targetPath)) {
            Path parentPath = targetPath.getParent();
            if (parentPath == null) {
                return "";
            }
            return getRelativePath(parentPath);
        }
        return normalizedPath;
    }

    /**
     * 上传文件（支持覆盖）
     */
    public String uploadFile(MultipartFile file, String relativePath, boolean overwrite) throws IOException {
        Path targetDir = getSafePath(relativePath);
        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }

        String fileName = sanitizeLeafName(file.getOriginalFilename(), "上传文件名不能为空");
        Path targetFile = targetDir.resolve(fileName);

        if (Files.exists(targetFile) && !overwrite) {
            // 生成新文件名
            String baseName = fileName.contains(".") ? fileName.substring(0, fileName.lastIndexOf(".")) : fileName;
            String extension = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf(".")) : "";
            int counter = 1;
            while (Files.exists(targetFile)) {
                String newFileName = baseName + "_" + counter + extension;
                targetFile = targetDir.resolve(newFileName);
                counter++;
            }
        }

        file.transferTo(targetFile.toFile());
        return targetFile.getFileName().toString();
    }

    /**
     * 批量上传
     */
    public List<String> uploadMultipleFiles(MultipartFile[] files, String relativePath, boolean overwrite) throws IOException {
        List<String> uploadedFiles = new ArrayList<>();
        for (MultipartFile file : files) {
            if (!file.isEmpty()) {
                String fileName = uploadFile(file, relativePath, overwrite);
                uploadedFiles.add(fileName);
            }
        }
        return uploadedFiles;
    }

    /**
     * 下载文件
     */
    public Resource downloadFile(String relativePath) throws IOException {
        Path filePath = getSafePath(relativePath);
        if (!Files.exists(filePath) || Files.isDirectory(filePath)) {
            throw new IOException("文件不存在或不是文件");
        }
        return new FileSystemResource(filePath.toFile());
    }

    /**
     * 删除文件或目录
     */
    public boolean deleteFile(String relativePath) throws IOException {
        Path targetPath = getSafePath(relativePath);
        if (!Files.exists(targetPath)) {
            throw new IOException("文件或目录不存在");
        }
        return deleteRecursively(targetPath);
    }

    /**
     * 批量删除
     */
    public int deleteMultipleFiles(List<String> paths) throws IOException {
        int deletedCount = 0;
        for (String path : paths) {
            try {
                if (deleteFile(path)) {
                    deletedCount++;
                }
            } catch (Exception e) {
                // 继续删除其他文件
            }
        }
        return deletedCount;
    }

    /**
     * 重命名
     */
    public String renameFile(String relativePath, String newName) throws IOException {
        Path sourcePath = getSafePath(relativePath);
        if (!Files.exists(sourcePath)) {
            throw new IOException("文件或目录不存在");
        }

        Path parentPath = sourcePath.getParent();
        Path targetPath = parentPath.resolve(sanitizeLeafName(newName, "新名称不能为空"));

        if (Files.exists(targetPath)) {
            throw new IOException("目标文件已存在");
        }

        Files.move(sourcePath, targetPath);
        return getRelativePath(targetPath);
    }

    /**
     * 创建目录
     */
    public String createDirectory(String parentPath, String dirName) throws IOException {
        Path parentDir = getSafePath(parentPath);
        if (!Files.exists(parentDir)) {
            Files.createDirectories(parentDir);
        }

        Path newDir = parentDir.resolve(sanitizeLeafName(dirName, "目录名不能为空"));
        if (Files.exists(newDir)) {
            throw new IOException("目录已存在");
        }

        Files.createDirectories(newDir);
        return getRelativePath(newDir);
    }

    /**
     * 压缩文件/目录
     */
    public String compressFiles(List<String> paths, String zipName, String targetPath) throws IOException {
        if (paths == null || paths.isEmpty()) {
            throw new IOException("没有选择要压缩的文件");
        }

        Path targetDir = getSafePath(targetPath);
        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }

        if (StringUtils.isBlank(zipName)) {
            zipName = "archive_" + System.currentTimeMillis() + ".zip";
        }
        if (!zipName.endsWith(".zip")) {
            zipName += ".zip";
        }

        Path zipFile = targetDir.resolve(zipName);

        try (ZipArchiveOutputStream zos = new ZipArchiveOutputStream(Files.newOutputStream(zipFile))) {
            for (String pathStr : paths) {
                Path sourcePath = getSafePath(pathStr);
                if (Files.exists(sourcePath)) {
                    addToZip(zos, sourcePath, sourcePath.getFileName().toString());
                }
            }
        }

        return getRelativePath(zipFile);
    }

    /**
     * 解压文件
     */
    public String extractZip(String zipPath, String targetPath) throws IOException {
        Path zipFilePath = getSafePath(zipPath);
        if (!Files.exists(zipFilePath) || !zipPath.endsWith(".zip")) {
            throw new IOException("ZIP 文件不存在或格式不正确");
        }

        Path targetDir = StringUtils.isBlank(targetPath)
                ? zipFilePath.getParent().resolve(zipFilePath.getFileName().toString().replace(".zip", ""))
                : getSafePath(targetPath);

        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }

        try (ZipArchiveInputStream zis = new ZipArchiveInputStream(Files.newInputStream(zipFilePath))) {
            ZipArchiveEntry entry;
            while ((entry = zis.getNextZipEntry()) != null) {
                Path entryPath = resolveZipEntryPath(targetDir, entry);
                if (entry.isDirectory()) {
                    Files.createDirectories(entryPath);
                } else {
                    Files.createDirectories(entryPath.getParent());
                    Files.copy(zis, entryPath, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }

        return getRelativePath(targetDir);
    }

    /**
     * 获取文件信息
     */
    public Map<String, Object> getFileInfo(String relativePath) throws IOException {
        Path filePath = getSafePath(relativePath);
        if (!Files.exists(filePath)) {
            throw new IOException("文件不存在");
        }

        BasicFileAttributes attrs = Files.readAttributes(filePath, BasicFileAttributes.class);
        Map<String, Object> info = new HashMap<>();
        info.put("name", filePath.getFileName().toString());
        info.put("path", relativePath);
        info.put("absolutePath", filePath.toAbsolutePath().toString());
        info.put("isDirectory", Files.isDirectory(filePath));
        info.put("size", attrs.size());
        info.put("sizeFormatted", formatFileSize(attrs.size()));
        info.put("created", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(attrs.creationTime().toMillis())));
        info.put("lastModified", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(attrs.lastModifiedTime().toMillis())));
        info.put("lastAccess", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(attrs.lastAccessTime().toMillis())));

        if (!Files.isDirectory(filePath)) {
            String extension = getFileExtension(filePath.getFileName().toString());
            info.put("extension", extension);
        }

        return info;
    }

    /**
     * 搜索文件
     */
    public List<Map<String, Object>> searchFiles(String keyword, String basePath) throws IOException {
        Path searchRoot = getSafePath(basePath);
        List<Map<String, Object>> results = new ArrayList<>();

        Files.walkFileTree(searchRoot, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (file.getFileName().toString().toLowerCase().contains(keyword.toLowerCase())) {
                    addFileInfo(file, results);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.getFileName().toString().toLowerCase().contains(keyword.toLowerCase())) {
                    addFileInfo(dir, results);
                }
                return FileVisitResult.CONTINUE;
            }
        });

        return results;
    }

    // ========== 私有辅助方法 ==========

    private Path getSafePath(String relativePath) throws IOException {
        Path basePath = getBasePath();
        Path targetPath = basePath;
        String normalizedRelativePath = normalizeClientPath(relativePath);

        if (StringUtils.isNotBlank(normalizedRelativePath)) {
            targetPath = basePath.resolve(normalizedRelativePath).normalize();
        }

        if (!targetPath.startsWith(basePath)) {
            throw new IOException("路径访问被拒绝");
        }

        return targetPath;
    }

    // 文件名只允许是叶子节点，避免通过文件名再次拼出路径穿越。
    private String sanitizeLeafName(String rawName, String emptyMessage) throws IOException {
        if (StringUtils.isBlank(rawName)) {
            throw new IOException(emptyMessage);
        }

        String normalized = Paths.get(rawName).getFileName().toString().trim();
        if (StringUtils.isBlank(normalized)) {
            throw new IOException(emptyMessage);
        }
        if (normalized.contains("..") || normalized.contains("/") || normalized.contains("\\")) {
            throw new IOException("文件名或目录名不合法");
        }
        return normalized;
    }

    // 逐条校验 ZIP 内部路径，阻止 ../../ 逃逸出目标目录。
    private Path resolveZipEntryPath(Path targetDir, ZipArchiveEntry entry) throws IOException {
        Path normalizedTarget = targetDir.toAbsolutePath().normalize();
        Path resolved = normalizedTarget.resolve(entry.getName()).normalize();
        if (!resolved.startsWith(normalizedTarget)) {
            throw new IOException("ZIP 条目路径非法: " + entry.getName());
        }
        return resolved;
    }

    private String getRelativePath(Path path) {
        Path basePath = getBasePath();
        String relative = basePath.relativize(path.toAbsolutePath().normalize()).toString();
        return relative.replace('\\', '/');
    }

    // 过滤掉 macOS 文件系统自动生成的图标元数据文件，避免污染文件列表。
    private boolean shouldHideFromFileManager(Path path) {
        Path fileName = path.getFileName();
        if (fileName == null) {
            return false;
        }
        String name = fileName.toString();
        return ".VolumeIcon.icns".equals(name) || ".DS_Store".equals(name) || name.startsWith("._");
    }

    private boolean deleteRecursively(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
                for (Path entry : stream) {
                    deleteRecursively(entry);
                }
            }
        }
        return Files.deleteIfExists(path);
    }

    private void addToZip(ZipArchiveOutputStream zos, Path sourcePath, String entryName) throws IOException {
        if (Files.isDirectory(sourcePath)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(sourcePath)) {
                for (Path entry : stream) {
                    String subEntryName = entryName + "/" + entry.getFileName().toString();
                    addToZip(zos, entry, subEntryName);
                }
            }
        } else {
            ZipArchiveEntry entry = new ZipArchiveEntry(entryName);
            zos.putArchiveEntry(entry);
            Files.copy(sourcePath, zos);
            zos.closeArchiveEntry();
        }
    }

    private void addFileInfo(Path path, List<Map<String, Object>> results) {
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
            Map<String, Object> fileInfo = new HashMap<>();
            fileInfo.put("name", path.getFileName().toString());
            fileInfo.put("path", getRelativePath(path));
            fileInfo.put("isDirectory", Files.isDirectory(path));
            fileInfo.put("size", attrs.size());
            fileInfo.put("sizeFormatted", formatFileSize(attrs.size()));
            results.add(fileInfo);
        } catch (IOException ignored) {}
    }

    private String formatFileSize(long size) {
        if (size < 1024) return size + " B";
        int z = (63 - Long.numberOfLeadingZeros(size)) / 10;
        return String.format("%.1f %sB", (double) size / (1L << (z * 10)), " KMGTPE".charAt(z));
    }

    private String getFileExtension(String fileName) {
        int lastDot = fileName.lastIndexOf(".");
        if (lastDot > 0) {
            return fileName.substring(lastDot + 1).toLowerCase();
        }
        return "";
    }
}
