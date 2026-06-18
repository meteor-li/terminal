package com.terminal.controller;

import com.terminal.service.FileService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 文件服务器控制器
 */
@RestController
@RequestMapping("/api/file")
@CrossOrigin(origins = "*")
public class FileController {

    @Autowired
    private FileService fileService;

    private String normalizePath(String path) {
        return fileService.normalizeClientPath(path);
    }

    /**
     * 获取文件列表
     */
    @GetMapping("/list")
    public Map<String, Object> listFiles(@RequestParam(defaultValue = "") String path) {
        Map<String, Object> result = new HashMap<>();
        try {
            String normalizedPath = fileService.normalizeDirectoryPath(path);
            List<Map<String, Object>> files = fileService.listFiles(normalizedPath);
            result.put("success", true);
            result.put("data", files);
            result.put("currentPath", normalizedPath);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 上传文件（支持覆盖）
     */
    @PostMapping("/upload")
    public Map<String, Object> uploadFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "") String path,
            @RequestParam(defaultValue = "false") boolean overwrite) {
        Map<String, Object> result = new HashMap<>();
        try {
            String fileName = fileService.uploadFile(file, normalizePath(path), overwrite);
            result.put("success", true);
            result.put("message", "上传成功");
            result.put("fileName", fileName);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 批量上传
     */
    @PostMapping("/upload/batch")
    public Map<String, Object> uploadMultipleFiles(
            @RequestParam("files") MultipartFile[] files,
            @RequestParam(defaultValue = "") String path,
            @RequestParam(defaultValue = "false") boolean overwrite) {
        Map<String, Object> result = new HashMap<>();
        try {
            List<String> uploadedFiles = fileService.uploadMultipleFiles(files, normalizePath(path), overwrite);
            result.put("success", true);
            result.put("message", "上传成功");
            result.put("files", uploadedFiles);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 下载文件
     */
    @GetMapping("/download")
    public ResponseEntity<Resource> downloadFile(
            @RequestParam String path,
            HttpServletRequest request) {
        try {
            Resource resource = fileService.downloadFile(normalizePath(path));
            String contentType = request.getServletContext().getMimeType(resource.getFilename());
            if (contentType == null) {
                contentType = "application/octet-stream";
            }

            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(contentType))
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + resource.getFilename() + "\"")
                    .body(resource);
        } catch (Exception e) {
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * 预览文件（在线查看）
     */
    @GetMapping("/preview")
    public ResponseEntity<Resource> previewFile(@RequestParam String path) {
        try {
            Resource resource = fileService.downloadFile(normalizePath(path));
            String contentType = getContentType(path);

            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(contentType))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + resource.getFilename() + "\"")
                    .body(resource);
        } catch (Exception e) {
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * 删除文件或目录
     */
    @DeleteMapping("/delete")
    public Map<String, Object> deleteFile(@RequestParam String path) {
        Map<String, Object> result = new HashMap<>();
        try {
            boolean deleted = fileService.deleteFile(normalizePath(path));
            result.put("success", true);
            result.put("message", deleted ? "删除成功" : "删除失败");
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 批量删除
     */
    @DeleteMapping("/delete/batch")
    public Map<String, Object> deleteMultipleFiles(@RequestBody List<String> paths) {
        Map<String, Object> result = new HashMap<>();
        try {
            List<String> normalizedPaths = new java.util.ArrayList<>();
            for (String path : paths) {
                normalizedPaths.add(normalizePath(path));
            }
            int deletedCount = fileService.deleteMultipleFiles(normalizedPaths);
            result.put("success", true);
            result.put("message", "成功删除 " + deletedCount + " 个文件/目录");
            result.put("deletedCount", deletedCount);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 重命名文件或目录
     */
    @PutMapping("/rename")
    public Map<String, Object> renameFile(
            @RequestParam String path,
            @RequestParam String newName) {
        Map<String, Object> result = new HashMap<>();
        try {
            String newPath = fileService.renameFile(normalizePath(path), newName);
            result.put("success", true);
            result.put("message", "重命名成功");
            result.put("newPath", newPath);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 创建目录
     */
    @PostMapping("/mkdir")
    public Map<String, Object> createDirectory(
            @RequestParam String path,
            @RequestParam String dirName) {
        Map<String, Object> result = new HashMap<>();
        try {
            String newDirPath = fileService.createDirectory(normalizePath(path), dirName);
            result.put("success", true);
            result.put("message", "目录创建成功");
            result.put("path", newDirPath);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 压缩文件/目录
     */
    @PostMapping("/compress")
    public Map<String, Object> compressFiles(
            @RequestBody Map<String, Object> request) {
        Map<String, Object> result = new HashMap<>();
        try {
            List<String> paths = (List<String>) request.get("paths");
            String zipName = (String) request.get("zipName");
            String targetPath = normalizePath((String) request.getOrDefault("targetPath", ""));
            List<String> normalizedPaths = new java.util.ArrayList<>();
            for (String path : paths) {
                normalizedPaths.add(normalizePath(path));
            }

            String zipFilePath = fileService.compressFiles(normalizedPaths, zipName, targetPath);
            result.put("success", true);
            result.put("message", "压缩成功");
            result.put("zipFilePath", zipFilePath);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 解压文件
     */
    @PostMapping("/extract")
    public Map<String, Object> extractZip(
            @RequestParam String zipPath,
            @RequestParam(defaultValue = "") String targetPath) {
        Map<String, Object> result = new HashMap<>();
        try {
            String extractedPath = fileService.extractZip(normalizePath(zipPath), normalizePath(targetPath));
            result.put("success", true);
            result.put("message", "解压成功");
            result.put("extractedPath", extractedPath);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 获取文件信息
     */
    @GetMapping("/info")
    public Map<String, Object> getFileInfo(@RequestParam String path) {
        Map<String, Object> result = new HashMap<>();
        try {
            Map<String, Object> info = fileService.getFileInfo(normalizePath(path));
            result.put("success", true);
            result.put("data", info);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    /**
     * 搜索文件
     */
    @GetMapping("/search")
    public Map<String, Object> searchFiles(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "") String basePath) {
        Map<String, Object> result = new HashMap<>();
        try {
            List<Map<String, Object>> results = fileService.searchFiles(keyword, normalizePath(basePath));
            result.put("success", true);
            result.put("data", results);
            result.put("count", results.size());
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    private String getContentType(String filename) {
        if (filename.endsWith(".html") || filename.endsWith(".htm")) return "text/html";
        if (filename.endsWith(".css")) return "text/css";
        if (filename.endsWith(".js")) return "application/javascript";
        if (filename.endsWith(".json")) return "application/json";
        if (filename.endsWith(".png")) return "image/png";
        if (filename.endsWith(".jpg") || filename.endsWith(".jpeg")) return "image/jpeg";
        if (filename.endsWith(".gif")) return "image/gif";
        if (filename.endsWith(".svg")) return "image/svg+xml";
        if (filename.endsWith(".pdf")) return "application/pdf";
        if (filename.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }
}
