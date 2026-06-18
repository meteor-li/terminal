package com.terminal.service;

import oshi.SystemInfo;
import oshi.hardware.*;
import oshi.software.os.*;
import oshi.util.FormatUtil;
import org.springframework.stereotype.Service;
import java.util.*;

/**
 * 监控服务
 */
@Service
public class MonitorService {

    private final SystemInfo systemInfo = new SystemInfo();
    private final HardwareAbstractionLayer hardware = systemInfo.getHardware();
    private final OperatingSystem os = systemInfo.getOperatingSystem();

    // 缓存上一次的 CPU ticks
    private long[] prevTicks = null;
    private long[] prevPerCoreTicks = null;

    /**
     * 获取系统概览信息
     */
    public Map<String, Object> getSystemOverview() {
        Map<String, Object> result = new HashMap<>();

        // 操作系统信息
        result.put("osName", os.getFamily());
        result.put("osVersion", os.getVersionInfo().getVersion());
        result.put("osManufacturer", os.getManufacturer());

        // 系统运行时间
        result.put("uptime", os.getSystemUptime());
        result.put("uptimeFormatted", formatUptime(os.getSystemUptime()));

        // 当前时间
        result.put("currentTime", new Date());

        return result;
    }

    /**
     * 获取 CPU 信息
     */
    public Map<String, Object> getCpuInfo() {
        Map<String, Object> result = new HashMap<>();
        CentralProcessor processor = hardware.getProcessor();

        // CPU 基本信息
        result.put("name", processor.getProcessorIdentifier().getName());
        result.put("physicalCores", processor.getPhysicalProcessorCount());
        result.put("logicalCores", processor.getLogicalProcessorCount());
        result.put("maxFreq", processor.getMaxFreq() / 1000000.0 + " GHz");

        // 获取当前 CPU ticks
        long[] currentTicks = processor.getSystemCpuLoadTicks();
        double cpuUsage = 0.0;

        if (prevTicks != null) {
            // 计算整体 CPU 使用率
            double load = processor.getSystemCpuLoadBetweenTicks(prevTicks);
            cpuUsage = load * 100;
        } else {
            // 第一次采样，获取瞬时负载
            double[] loadAverage = processor.getSystemLoadAverage(1);
            cpuUsage = loadAverage[0] < 0 ? 0 : loadAverage[0] * 100;
        }

        result.put("usage", Math.round(cpuUsage * 100) / 100.0);

        // 系统负载
        double[] loadAverage = processor.getSystemLoadAverage(3);
        result.put("loadAverage1", loadAverage[0] < 0 ? 0 : Math.round(loadAverage[0] * 100) / 100.0);
        result.put("loadAverage5", loadAverage[1] < 0 ? 0 : Math.round(loadAverage[1] * 100) / 100.0);
        result.put("loadAverage15", loadAverage[2] < 0 ? 0 : Math.round(loadAverage[2] * 100) / 100.0);

        // 每个 CPU 核心使用率 - 修复方法调用
        List<Double> cores = new ArrayList<>();
        int coreCount = processor.getLogicalProcessorCount();

        if (prevPerCoreTicks != null && prevPerCoreTicks.length == coreCount) {
            // 获取每个核心的 ticks
            long[][] perCoreTicks = processor.getProcessorCpuLoadTicks();
            for (int i = 0; i < coreCount; i++) {
                double coreLoad = calculateCpuLoadBetweenTicks(prevPerCoreTicks, perCoreTicks[i], i);
                cores.add(Math.round(coreLoad * 100 * 100) / 100.0);
            }
            // 更新缓存
            flattenPerCoreTicks(perCoreTicks);
        } else {
            // 初始化，所有核心为 0
            for (int i = 0; i < coreCount; i++) {
                cores.add(0.0);
            }
            // 初始化缓存
            long[][] perCoreTicks = processor.getProcessorCpuLoadTicks();
            flattenPerCoreTicks(perCoreTicks);
        }

        result.put("perCoreUsage", cores);

        // 更新缓存
        prevTicks = currentTicks;

        return result;
    }

    /**
     * 计算单个核心的 CPU 使用率
     */
    private double calculateCpuLoadBetweenTicks(long[] prevTicks, long[] currentTicks, int coreIndex) {
        if (prevTicks == null || currentTicks == null) return 0.0;

        long total = 0;
        long idle = 0;

        // 总计时间 = user + nice + system + idle + iowait + irq + softirq + steal
        for (int i = 0; i < Math.min(prevTicks.length, currentTicks.length); i++) {
            total += currentTicks[i] - prevTicks[i];
        }

        // 空闲时间 = idle + iowait (通常索引 3 和 4)
        if (prevTicks.length > 3 && currentTicks.length > 3) {
            idle = (currentTicks[3] - prevTicks[3]);  // idle
            if (prevTicks.length > 4 && currentTicks.length > 4) {
                idle += (currentTicks[4] - prevTicks[4]);  // iowait
            }
        }

        if (total == 0) return 0.0;
        return 1.0 - (double) idle / total;
    }

    /**
     * 将二维数组展平为一维数组缓存
     */
    private void flattenPerCoreTicks(long[][] perCoreTicks) {
        if (perCoreTicks == null) return;
        int totalCores = perCoreTicks.length;
        int tickTypes = perCoreTicks[0].length;
        prevPerCoreTicks = new long[totalCores * tickTypes];
        for (int i = 0; i < totalCores; i++) {
            System.arraycopy(perCoreTicks[i], 0, prevPerCoreTicks, i * tickTypes, tickTypes);
        }
    }

    /**
     * 获取内存信息
     */
    public Map<String, Object> getMemoryInfo() {
        Map<String, Object> result = new HashMap<>();
        GlobalMemory memory = hardware.getMemory();

        long total = memory.getTotal();
        long available = memory.getAvailable();
        long used = total - available;

        result.put("total", total);
        result.put("totalFormatted", FormatUtil.formatBytes(total));
        result.put("used", used);
        result.put("usedFormatted", FormatUtil.formatBytes(used));
        result.put("available", available);
        result.put("availableFormatted", FormatUtil.formatBytes(available));
        result.put("usage", Math.round((double) used / total * 100 * 100) / 100.0);

        // Swap 信息
        VirtualMemory vm = memory.getVirtualMemory();
        long swapTotal = vm.getSwapTotal();
        long swapUsed = vm.getSwapUsed();

        result.put("swapTotal", swapTotal);
        result.put("swapTotalFormatted", FormatUtil.formatBytes(swapTotal));
        result.put("swapUsed", swapUsed);
        result.put("swapUsedFormatted", FormatUtil.formatBytes(swapUsed));
        if (swapTotal > 0) {
            result.put("swapUsage", Math.round((double) swapUsed / swapTotal * 100 * 100) / 100.0);
        } else {
            result.put("swapUsage", 0);
        }

        return result;
    }

    /**
     * 获取磁盘信息
     */
    public List<Map<String, Object>> getDiskInfo() {
        List<Map<String, Object>> result = new ArrayList<>();
        List<HWDiskStore> diskStores = hardware.getDiskStores();

        for (HWDiskStore disk : diskStores) {
            Map<String, Object> diskInfo = new HashMap<>();
            diskInfo.put("name", disk.getName());
            diskInfo.put("model", disk.getModel());
            diskInfo.put("size", disk.getSize());
            diskInfo.put("sizeFormatted", FormatUtil.formatBytes(disk.getSize()));
            diskInfo.put("reads", disk.getReads());
            diskInfo.put("writes", disk.getWrites());
            result.add(diskInfo);
        }
        return result;
    }

    /**
     * 获取文件系统信息
     */
    public List<Map<String, Object>> getFileSystemInfo() {
        List<Map<String, Object>> result = new ArrayList<>();
        List<OSFileStore> fileStores = os.getFileSystem().getFileStores();

        for (OSFileStore fs : fileStores) {
            Map<String, Object> fsInfo = new HashMap<>();
            fsInfo.put("name", fs.getName());
            fsInfo.put("mount", fs.getMount());
            fsInfo.put("type", fs.getType());

            long total = fs.getTotalSpace();
            long used = fs.getTotalSpace() - fs.getUsableSpace();
            long free = fs.getUsableSpace();

            fsInfo.put("total", total);
            fsInfo.put("totalFormatted", FormatUtil.formatBytes(total));
            fsInfo.put("used", used);
            fsInfo.put("usedFormatted", FormatUtil.formatBytes(used));
            fsInfo.put("free", free);
            fsInfo.put("freeFormatted", FormatUtil.formatBytes(free));

            if (total > 0) {
                fsInfo.put("usage", Math.round((double) used / total * 100 * 100) / 100.0);
            } else {
                fsInfo.put("usage", 0);
            }

            result.add(fsInfo);
        }
        return result;
    }

    /**
     * 获取网络信息
     */
    public List<Map<String, Object>> getNetworkInfo() {
        List<Map<String, Object>> result = new ArrayList<>();
        List<NetworkIF> networks = hardware.getNetworkIFs();

        for (NetworkIF net : networks) {
            if (net.getBytesRecv() > 0 || net.getBytesSent() > 0) {
                Map<String, Object> netInfo = new HashMap<>();
                netInfo.put("name", net.getName());
                netInfo.put("displayName", net.getDisplayName());
                String[] ipv4 = net.getIPv4addr();
                if (ipv4 != null && ipv4.length > 0) {
                    netInfo.put("ipv4", ipv4[0]);
                } else {
                    netInfo.put("ipv4", "N/A");
                }
                netInfo.put("mac", net.getMacaddr());
                netInfo.put("bytesReceived", net.getBytesRecv());
                netInfo.put("bytesReceivedFormatted", FormatUtil.formatBytes(net.getBytesRecv()));
                netInfo.put("bytesSent", net.getBytesSent());
                netInfo.put("bytesSentFormatted", FormatUtil.formatBytes(net.getBytesSent()));
                netInfo.put("speed", net.getSpeed() / 1000000 + " Mbps");
                result.add(netInfo);
            }
        }
        return result;
    }

    /**
     * 获取进程信息（Top 15）
     */
    public List<Map<String, Object>> getProcessInfo() {
        List<Map<String, Object>> result = new ArrayList<>();

        List<OSProcess> processes = os.getProcesses();

        // 按 CPU 使用率排序（降序）
        processes.sort((p1, p2) -> Double.compare(
                p2.getProcessCpuLoadCumulative(),
                p1.getProcessCpuLoadCumulative()
        ));

        int count = Math.min(15, processes.size());
        for (int i = 0; i < count; i++) {
            OSProcess proc = processes.get(i);
            Map<String, Object> procInfo = new HashMap<>();
            procInfo.put("pid", proc.getProcessID());
            procInfo.put("name", proc.getName());
            double cpuLoad = proc.getProcessCpuLoadCumulative();
            procInfo.put("cpuUsage", Math.round(cpuLoad * 100 * 100) / 100.0);
            procInfo.put("memoryUsage", proc.getResidentSetSize());
            procInfo.put("memoryFormatted", FormatUtil.formatBytes(proc.getResidentSetSize()));
            procInfo.put("state", getProcessState(proc.getState()));
            String command = proc.getCommandLine();
            if (command == null || command.isEmpty()) {
                command = proc.getName();
            }
            procInfo.put("command", command);
            result.add(procInfo);
        }

        return result;
    }

    /**
     * 获取进程状态字符串
     */
    private String getProcessState(OSProcess.State state) {
        if (state == null) return "UNKNOWN";
        switch (state) {
            case RUNNING: return "RUNNING";
            case SLEEPING: return "SLEEPING";
            case WAITING: return "WAITING";
            case ZOMBIE: return "ZOMBIE";
            case STOPPED: return "STOPPED";
            default: return state.name();
        }
    }

    /**
     * 获取所有监控数据（聚合）
     */
    public Map<String, Object> getAllMetrics() {
        Map<String, Object> result = new HashMap<>();
        result.put("overview", getSystemOverview());
        result.put("cpu", getCpuInfo());
        result.put("memory", getMemoryInfo());
        result.put("filesystems", getFileSystemInfo());
        result.put("processes", getProcessInfo());
        result.put("timestamp", System.currentTimeMillis());
        return result;
    }

    /**
     * 格式化运行时间
     */
    private String formatUptime(long seconds) {
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;

        if (days > 0) return String.format("%d天 %d小时 %d分钟", days, hours, minutes);
        if (hours > 0) return String.format("%d小时 %d分钟", hours, minutes);
        if (minutes > 0) return String.format("%d分钟 %d秒", minutes, secs);
        return String.format("%d秒", secs);
    }
}