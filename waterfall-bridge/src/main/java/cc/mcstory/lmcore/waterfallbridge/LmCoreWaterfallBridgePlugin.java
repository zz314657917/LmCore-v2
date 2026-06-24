package cc.mcstory.lmcore.waterfallbridge;

import net.md_5.bungee.api.plugin.Plugin;

import java.io.IOException;
import java.util.Map;
import java.util.logging.Level;

public final class LmCoreWaterfallBridgePlugin extends Plugin {
    private volatile ProxyIdentityBridgeServer bridgeServer;
    private volatile PlayerStateTransferBarrier transferBarrier;
    private volatile String transferBarrierChannel;
    private volatile LmCoreBridgeCommand bridgeCommand;
    private volatile ProxyRuntimeIdentity proxyRuntimeIdentity;

    @Override
    public void onEnable() {
        try {
            startBridge();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "LmCoreWaterfallBridge 启动失败。", e);
        }
    }

    @Override
    public void onDisable() {
        stopBridge();
    }

    private synchronized void startBridge() throws IOException {
        stopBridge();
        ProxyBridgeConfig config = ProxyBridgeConfig.load(this);
        proxyRuntimeIdentity = ProxyRuntimeIdentity.detect(getProxy());
        ProxyIdentityBridgeServer newServer = new ProxyIdentityBridgeServer(this, config);
        newServer.start();
        bridgeServer = newServer;
        LmCoreBridgeCommand newCommand = new LmCoreBridgeCommand(this);
        getProxy().getPluginManager().registerCommand(this, newCommand);
        bridgeCommand = newCommand;
        if (config.isTransferBarrierEnabled()) {
            getProxy().registerChannel(config.getTransferBarrierChannel());
            PlayerStateTransferBarrier newTransferBarrier = new PlayerStateTransferBarrier(this, config);
            getProxy().getPluginManager().registerListener(this, newTransferBarrier);
            transferBarrier = newTransferBarrier;
            transferBarrierChannel = config.getTransferBarrierChannel();
        }

        Map<String, ?> servers = getProxy().getServers();
        getLogger().info("LmCoreWaterfallBridge 已启动，监听 " + config.getListenerHost() + ":" + config.getListenerPort()
                + "，已发现代理子服 " + servers.size() + " 个，运行环境 " + proxyRuntimeIdentity.toLogLine() + "。");
        if (config.getSharedSecret().isEmpty()) {
            getLogger().warning("listener.shared-secret 为空，后端服请求会全部被拒绝。请尽快配置共享密钥。");
        }
    }

    ProxyRuntimeIdentity getProxyRuntimeIdentity() {
        ProxyRuntimeIdentity identity = proxyRuntimeIdentity;
        if (identity == null) {
            identity = ProxyRuntimeIdentity.detect(getProxy());
            proxyRuntimeIdentity = identity;
        }
        return identity;
    }

    private synchronized void stopBridge() {
        LmCoreBridgeCommand command = bridgeCommand;
        bridgeCommand = null;
        if (command != null) {
            getProxy().getPluginManager().unregisterCommand(command);
        }
        ProxyIdentityBridgeServer current = bridgeServer;
        bridgeServer = null;
        if (current != null) {
            current.stop();
        }
        PlayerStateTransferBarrier barrier = transferBarrier;
        transferBarrier = null;
        if (barrier != null) {
            getProxy().getPluginManager().unregisterListener(barrier);
            barrier.shutdown();
        }
        String channel = transferBarrierChannel;
        transferBarrierChannel = null;
        if (channel != null && !channel.trim().isEmpty()) {
            getProxy().unregisterChannel(channel);
        }
    }
}
