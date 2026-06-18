package com.terminal.service;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 承载 SFTP 文件浏览和目录操作逻辑，避免 controller 继续膨胀。
 */
@Service
public class SftpFileService {

    public List<Map<String, Object>> listFiles(ChannelSftp channel, String path) throws SftpException {
        @SuppressWarnings("unchecked")
        Vector<ChannelSftp.LsEntry> files = channel.ls(path);

        List<Map<String, Object>> fileList = new ArrayList<>();
        for (ChannelSftp.LsEntry entry : files) {
            String name = entry.getFilename();
            if (name.equals(".") || name.equals("..")) {
                continue;
            }

            Map<String, Object> fileInfo = new HashMap<>();
            fileInfo.put("name", name);
            fileInfo.put("path", path.equals("/") ? "/" + name : path + "/" + name);
            fileInfo.put("isDirectory", entry.getAttrs().isDir());
            fileInfo.put("size", entry.getAttrs().getSize());
            fileInfo.put("sizeFormatted", formatSize(entry.getAttrs().getSize()));
            fileInfo.put("permissions", getPermissions(entry.getAttrs()));
            fileInfo.put("lastModified", new Date(entry.getAttrs().getMTime() * 1000L));
            fileList.add(fileInfo);
        }

        fileList.sort((a, b) -> {
            boolean aDir = (Boolean) a.get("isDirectory");
            boolean bDir = (Boolean) b.get("isDirectory");
            if (aDir != bDir) {
                return aDir ? -1 : 1;
            }
            return ((String) a.get("name")).compareToIgnoreCase((String) b.get("name"));
        });

        return fileList;
    }

    public void ensureDirectoryExists(ChannelSftp channel, String path) throws SftpException {
        try {
            channel.stat(path);
        } catch (SftpException e) {
            String[] dirs = path.split("/");
            String currentPath = "";
            for (String dir : dirs) {
                if (dir.isEmpty()) {
                    continue;
                }
                currentPath += "/" + dir;
                try {
                    channel.stat(currentPath);
                } catch (SftpException ex) {
                    channel.mkdir(currentPath);
                }
            }
        }
    }

    public void deleteDirectory(ChannelSftp channel, String path) throws SftpException {
        @SuppressWarnings("unchecked")
        Vector<ChannelSftp.LsEntry> files = channel.ls(path);
        for (ChannelSftp.LsEntry entry : files) {
            String name = entry.getFilename();
            if (name.equals(".") || name.equals("..")) {
                continue;
            }
            String fullPath = path.endsWith("/") ? path + name : path + "/" + name;
            if (entry.getAttrs().isDir()) {
                deleteDirectory(channel, fullPath);
            } else {
                channel.rm(fullPath);
            }
        }
        channel.rmdir(path);
    }

    public void rename(ChannelSftp channel, String oldPath, String newPath) throws SftpException {
        channel.rename(oldPath, newPath);
    }

    public void createDirectory(ChannelSftp channel, String fullPath) throws SftpException {
        try {
            channel.mkdir(fullPath);
        } catch (SftpException e) {
            if (e.id != ChannelSftp.SSH_FX_FAILURE) {
                throw e;
            }
        }
    }

    public String formatSize(long size) {
        if (size < 1024) {
            return size + " B";
        }
        int z = (63 - Long.numberOfLeadingZeros(size)) / 10;
        return String.format("%.1f %sB", (double) size / (1L << (z * 10)), " KMGTPE".charAt(z));
    }

    public String getPermissions(SftpATTRS attrs) {
        StringBuilder perms = new StringBuilder();
        int mode = attrs.getPermissions();
        perms.append((mode & 0x400) != 0 ? "r" : "-");
        perms.append((mode & 0x200) != 0 ? "w" : "-");
        perms.append((mode & 0x100) != 0 ? "x" : "-");
        perms.append((mode & 0x040) != 0 ? "r" : "-");
        perms.append((mode & 0x020) != 0 ? "w" : "-");
        perms.append((mode & 0x010) != 0 ? "x" : "-");
        perms.append((mode & 0x004) != 0 ? "r" : "-");
        perms.append((mode & 0x002) != 0 ? "w" : "-");
        perms.append((mode & 0x001) != 0 ? "x" : "-");
        return perms.toString();
    }
}
