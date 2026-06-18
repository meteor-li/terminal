package com.terminal.service;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 端口代理服务
 */
@Service
public class PortProxyService {

    private static final Logger logger = LoggerFactory.getLogger(PortProxyService.class);

    private final Map<String, ProxyInfo> activeProxies = new ConcurrentHashMap<>();
    private final ExecutorService executorService = Executors.newCachedThreadPool();

    // 配置参数
    private static final int IDLE_TIMEOUT_MS = 300000;      // 空闲超时: 5分钟
    private static final int MAX_CONNECTIONS = 100;         // 最大并发连接数
    private static final int BUFFER_SIZE = 8192;            // 缓冲区大小
    private static final int SO_TIMEOUT_MS = 60000;         // Socket 读取超时: 1分钟
    private static final int KEEP_ALIVE_INTERVAL_MS = 30000; // 保活间隔: 30秒

    /**
     * 创建端口代理
     */
    public ProxyInfo createProxy(String name, String remoteHost, int remotePort, int localPort,
                                 String sshHost, int sshPort, String sshUsername, String sshPassword,
                                 boolean useLocalServer) throws Exception {

        String proxyId = UUID.randomUUID().toString().substring(0, 8);

        if (useLocalServer) {
            return createDirectProxy(proxyId, name, remoteHost, remotePort, localPort);
        } else {
            return createSshTunnel(proxyId, name, remoteHost, remotePort, localPort,
                    sshHost, sshPort, sshUsername, sshPassword);
        }
    }

    /**
     * 创建本地直接转发代理
     */
    private ProxyInfo createDirectProxy(String proxyId, String name, String remoteHost,
                                        int remotePort, int localPort) throws Exception {

        ServerSocket serverSocket = new ServerSocket(localPort);
        serverSocket.setSoTimeout(SO_TIMEOUT_MS);  // 设置 accept 超时

        ProxyInfo proxyInfo = new ProxyInfo();
        proxyInfo.setId(proxyId);
        proxyInfo.setName(name);
        proxyInfo.setRemoteHost(remoteHost);
        proxyInfo.setRemotePort(remotePort);
        proxyInfo.setLocalPort(localPort);
        proxyInfo.setSshHost("direct");
        proxyInfo.setStatus("RUNNING");
        proxyInfo.setCreateTime(System.currentTimeMillis());
        proxyInfo.setLastActiveTime(System.currentTimeMillis());
        proxyInfo.setServerSocket(serverSocket);
        proxyInfo.setUseDirect(true);
        proxyInfo.setConnectionCount(new AtomicLong(0));

        activeProxies.put(proxyId, proxyInfo);

        // 启动代理主线程
        startProxyAcceptor(proxyId, serverSocket, remoteHost, remotePort);
        // 启动健康检查线程
        startHealthCheck(proxyId);

        logger.info("本地直接转发代理创建成功: {} -> {}:{} (空闲超时: {}秒)",
                localPort, remoteHost, remotePort, IDLE_TIMEOUT_MS / 1000);

        return proxyInfo;
    }

    /**
     * 创建 SSH 隧道代理
     */
    private ProxyInfo createSshTunnel(String proxyId, String name, String remoteHost, int remotePort,
                                      int localPort, String sshHost, int sshPort,
                                      String sshUsername, String sshPassword) throws Exception {

        JSch jsch = new JSch();
        Session session = jsch.getSession(sshUsername, sshHost, sshPort);
        session.setPassword(sshPassword);
        session.setConfig("StrictHostKeyChecking", "no");
        session.setConfig("ServerAliveInterval", "30");      // SSH 保活间隔 30秒
        session.setConfig("ServerAliveCountMax", "3");       // 最多3次失败后断开
        session.connect(30000);

        session.setPortForwardingL(localPort, remoteHost, remotePort);

        ProxyInfo proxyInfo = new ProxyInfo();
        proxyInfo.setId(proxyId);
        proxyInfo.setName(name);
        proxyInfo.setRemoteHost(remoteHost);
        proxyInfo.setRemotePort(remotePort);
        proxyInfo.setLocalPort(localPort);
        proxyInfo.setSshHost(sshHost);
        proxyInfo.setSshPort(sshPort);
        proxyInfo.setSshUsername(sshUsername);
        proxyInfo.setStatus("RUNNING");
        proxyInfo.setCreateTime(System.currentTimeMillis());
        proxyInfo.setLastActiveTime(System.currentTimeMillis());
        proxyInfo.setSession(session);
        proxyInfo.setUseDirect(false);
        proxyInfo.setConnectionCount(new AtomicLong(0));

        activeProxies.put(proxyId, proxyInfo);

        // 启动健康检查线程
        startHealthCheck(proxyId);

        logger.info("SSH 隧道代理创建成功: 本地端口 {} -> 远程 {}:{} (通过 SSH {}:{})",
                localPort, remoteHost, remotePort, sshHost, sshPort);

        return proxyInfo;
    }

    /**
     * 启动代理接收器
     */
    private void startProxyAcceptor(String proxyId, ServerSocket serverSocket,
                                    String remoteHost, int remotePort) {
        Thread acceptorThread = new Thread(() -> {
            ProxyInfo proxy = activeProxies.get(proxyId);
            while (proxy != null && proxy.getStatus().equals("RUNNING") && !serverSocket.isClosed()) {
                try {
                    Socket clientSocket = serverSocket.accept();

                    // 检查连接数限制
                    if (proxy.getConnectionCount().get() >= MAX_CONNECTIONS) {
                        logger.warn("代理 {} 连接数已达上限 {}, 拒绝新连接", proxyId, MAX_CONNECTIONS);
                        clientSocket.close();
                        continue;
                    }

                    proxy.getConnectionCount().incrementAndGet();
                    proxy.setLastActiveTime(System.currentTimeMillis());

                    // 配置客户端 Socket
                    configureSocket(clientSocket);

                    // 提交转发任务
                    executorService.submit(() -> {
                        try {
                            Socket remoteSocket = new Socket();
                            configureSocket(remoteSocket);
                            remoteSocket.connect(new java.net.InetSocketAddress(remoteHost, remotePort), 10000);

                            // 双向转发，带空闲超时检测
                            forwardDataWithTimeout(clientSocket, remoteSocket, proxy);

                        } catch (Exception e) {
                            logger.debug("连接远程服务失败: {}:{} - {}", remoteHost, remotePort, e.getMessage());
                        } finally {
                            proxy.getConnectionCount().decrementAndGet();
                            try {
                                clientSocket.close();
                            } catch (Exception ignored) {
                            }
                        }
                    });

                } catch (SocketTimeoutException e) {
                    // accept 超时，继续循环
                } catch (IOException e) {
                    if (!serverSocket.isClosed()) {
                        logger.error("代理接收器错误: {}", e.getMessage());
                    }
                }
            }
        });
        acceptorThread.setDaemon(true);
        acceptorThread.start();
    }

    /**
     * 配置 Socket 参数
     */
    private void configureSocket(Socket socket) throws IOException {
        socket.setKeepAlive(true);           // 启用 TCP KeepAlive
        socket.setTcpNoDelay(true);          // 禁用 Nagle 算法
        socket.setSoTimeout(IDLE_TIMEOUT_MS); // 设置读取超时
        socket.setReceiveBufferSize(BUFFER_SIZE);
        socket.setSendBufferSize(BUFFER_SIZE);
    }

    /**
     * 带超时检测的双向转发
     */
    private void forwardDataWithTimeout(Socket clientSocket, Socket remoteSocket, ProxyInfo proxy) {
        CountDownLatch latch = new CountDownLatch(2);

        // 客户端 -> 远程
        Thread forward1 = new Thread(() -> {
            try {
                byte[] buffer = new byte[BUFFER_SIZE];
                int len;
                long lastReadTime = System.currentTimeMillis();

                while ((len = clientSocket.getInputStream().read(buffer)) != -1) {
                    remoteSocket.getOutputStream().write(buffer, 0, len);
                    remoteSocket.getOutputStream().flush();
                    lastReadTime = System.currentTimeMillis();
                    proxy.setLastActiveTime(lastReadTime);
                }
            } catch (SocketTimeoutException e) {
                logger.debug("客户端读取超时，连接关闭");
            } catch (Exception e) {
                logger.debug("转发连接关闭: {}", e.getMessage());
            } finally {
                latch.countDown();
            }
        });

        // 远程 -> 客户端
        Thread forward2 = new Thread(() -> {
            try {
                byte[] buffer = new byte[BUFFER_SIZE];
                int len;
                long lastReadTime = System.currentTimeMillis();

                while ((len = remoteSocket.getInputStream().read(buffer)) != -1) {
                    clientSocket.getOutputStream().write(buffer, 0, len);
                    clientSocket.getOutputStream().flush();
                    lastReadTime = System.currentTimeMillis();
                    proxy.setLastActiveTime(lastReadTime);
                }
            } catch (SocketTimeoutException e) {
                logger.debug("远程读取超时，连接关闭");
            } catch (Exception e) {
                logger.debug("转发连接关闭: {}", e.getMessage());
            } finally {
                latch.countDown();
            }
        });

        forward1.setDaemon(true);
        forward2.setDaemon(true);
        forward1.start();
        forward2.start();

        try {
            // 等待任一方向关闭，最多等待空闲超时时间
            boolean finished = latch.await(IDLE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!finished) {
                logger.debug("连接空闲超时，主动关闭");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            try {
                clientSocket.close();
            } catch (Exception ignored) {
            }
            try {
                remoteSocket.close();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 健康检查（定期检查代理状态，自动清理空闲代理）
     */
    private void startHealthCheck(String proxyId) {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleAtFixedRate(() -> {
            try {
                ProxyInfo proxy = activeProxies.get(proxyId);
                if (proxy == null) {
                    scheduler.shutdown();
                    return;
                }

                long now = System.currentTimeMillis();
                long idleTime = now - proxy.getLastActiveTime();

                // 检查是否空闲超时（30分钟无活动）
                if (idleTime > 30 * 60 * 1000 && proxy.getConnectionCount().get() == 0) {
                    logger.info("代理 {} 空闲超过30分钟，自动停止", proxyId);
                    stopProxy(proxyId);
                    scheduler.shutdown();
                    return;
                }

                // 检查 SSH 会话状态
                if (!proxy.isUseDirect()) {
                    Session session = proxy.getSession();
                    if (session == null || !session.isConnected()) {
                        logger.warn("代理 {} SSH 会话断开，尝试重连", proxyId);
                        boolean reconnected = tryReconnect(proxy);
                        if (!reconnected) {
                            stopProxy(proxyId);
                            scheduler.shutdown();
                        }
                    } else {
                        // 发送保活心跳
                        try {
                            session.sendKeepAliveMsg();
                        } catch (Exception e) {
                            // 忽略
                        }
                    }
                }

            } catch (Exception e) {
                logger.error("健康检查错误: {}", e.getMessage());
            }
        }, 30, KEEP_ALIVE_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * 尝试重连 SSH
     */
    private boolean tryReconnect(ProxyInfo proxy) {
        try {
            JSch jsch = new JSch();
            Session newSession = jsch.getSession(proxy.getSshUsername(), proxy.getSshHost(), proxy.getSshPort());
            newSession.setPassword(proxy.getSshPassword());
            newSession.setConfig("StrictHostKeyChecking", "no");
            newSession.setConfig("ServerAliveInterval", "30");
            newSession.connect(30000);

            newSession.setPortForwardingL(proxy.getLocalPort(), proxy.getRemoteHost(), proxy.getRemotePort());

            proxy.setSession(newSession);
            proxy.setStatus("RUNNING");
            proxy.setLastActiveTime(System.currentTimeMillis());

            logger.info("代理 {} 重连成功", proxy.getId());
            return true;
        } catch (Exception e) {
            logger.error("代理 {} 重连失败: {}", proxy.getId(), e.getMessage());
            return false;
        }
    }

    /**
     * 停止端口代理
     */
    public void stopProxy(String proxyId) throws Exception {
        ProxyInfo proxyInfo = activeProxies.remove(proxyId);
        if (proxyInfo != null) {
            if (proxyInfo.isUseDirect()) {
                ServerSocket serverSocket = proxyInfo.getServerSocket();
                if (serverSocket != null && !serverSocket.isClosed()) {
                    serverSocket.close();
                }
            } else {
                Session session = proxyInfo.getSession();
                if (session != null && session.isConnected()) {
                    try {
                        session.delPortForwardingL(proxyInfo.getLocalPort());
                    } catch (Exception e) {
                        logger.warn("删除端口转发失败: {}", e.getMessage());
                    }
                    session.disconnect();
                }
            }
            proxyInfo.setStatus("STOPPED");
            logger.info("端口代理已停止: {} -> {}:{}",
                    proxyInfo.getLocalPort(), proxyInfo.getRemoteHost(), proxyInfo.getRemotePort());
        }
    }

    /**
     * 获取所有代理列表
     */
    public List<ProxyInfo> listProxies() {
        List<ProxyInfo> list = new CopyOnWriteArrayList<>();
        for (Map.Entry<String, ProxyInfo> entry : activeProxies.entrySet()) {
            ProxyInfo proxy = entry.getValue();
            updateProxyStatus(proxy);
            list.add(proxy);
        }
        return list;
    }

    /**
     * 更新代理状态
     */
    private void updateProxyStatus(ProxyInfo proxy) {
        if (proxy.isUseDirect()) {
            boolean isRunning = proxy.getServerSocket() != null && !proxy.getServerSocket().isClosed();
            proxy.setStatus(isRunning ? "RUNNING" : "DISCONNECTED");
        } else {
            if (proxy.getSession() == null || !proxy.getSession().isConnected()) {
                proxy.setStatus("DISCONNECTED");
            } else {
                proxy.setStatus("RUNNING");
            }
        }
    }

    /**
     * 获取代理状态
     */
    public ProxyInfo getProxyStatus(String proxyId) {
        ProxyInfo proxy = activeProxies.get(proxyId);
        if (proxy != null) {
            updateProxyStatus(proxy);
        }
        return proxy;
    }

    /**
     * 代理信息类
     */
    public static class ProxyInfo {
        private String id;
        private String name;
        private String remoteHost;
        private int remotePort;
        private int localPort;
        private String sshHost;
        private int sshPort;
        private String sshUsername;
        private String sshPassword;  // 用于重连
        private String status;
        private long createTime;
        private long lastActiveTime;
        private boolean useDirect;
        private transient Session session;
        private transient ServerSocket serverSocket;
        private transient AtomicLong connectionCount;

        // Getters and Setters
        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getRemoteHost() {
            return remoteHost;
        }

        public void setRemoteHost(String remoteHost) {
            this.remoteHost = remoteHost;
        }

        public int getRemotePort() {
            return remotePort;
        }

        public void setRemotePort(int remotePort) {
            this.remotePort = remotePort;
        }

        public int getLocalPort() {
            return localPort;
        }

        public void setLocalPort(int localPort) {
            this.localPort = localPort;
        }

        public String getSshHost() {
            return sshHost;
        }

        public void setSshHost(String sshHost) {
            this.sshHost = sshHost;
        }

        public int getSshPort() {
            return sshPort;
        }

        public void setSshPort(int sshPort) {
            this.sshPort = sshPort;
        }

        public String getSshUsername() {
            return sshUsername;
        }

        public void setSshUsername(String sshUsername) {
            this.sshUsername = sshUsername;
        }

        public String getSshPassword() {
            return sshPassword;
        }

        public void setSshPassword(String sshPassword) {
            this.sshPassword = sshPassword;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        public long getCreateTime() {
            return createTime;
        }

        public void setCreateTime(long createTime) {
            this.createTime = createTime;
        }

        public long getLastActiveTime() {
            return lastActiveTime;
        }

        public void setLastActiveTime(long lastActiveTime) {
            this.lastActiveTime = lastActiveTime;
        }

        public boolean isUseDirect() {
            return useDirect;
        }

        public void setUseDirect(boolean useDirect) {
            this.useDirect = useDirect;
        }

        public Session getSession() {
            return session;
        }

        public void setSession(Session session) {
            this.session = session;
        }

        public ServerSocket getServerSocket() {
            return serverSocket;
        }

        public void setServerSocket(ServerSocket serverSocket) {
            this.serverSocket = serverSocket;
        }

        public AtomicLong getConnectionCount() {
            return connectionCount;
        }

        public void setConnectionCount(AtomicLong connectionCount) {
            this.connectionCount = connectionCount;
        }
    }
}