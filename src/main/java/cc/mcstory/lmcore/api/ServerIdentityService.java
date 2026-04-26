package cc.mcstory.lmcore.api;

public interface ServerIdentityService {
    String serverId();

    String serverGroup();

    String serverDisplayName();

    String statusMessage();
}
