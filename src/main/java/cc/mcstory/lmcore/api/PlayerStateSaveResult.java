package cc.mcstory.lmcore.api;

public enum PlayerStateSaveResult {
    SUCCESS,
    NO_CHANGES,
    DATA_NOT_READY,
    STALE_SESSION,
    STALE_REVISION,
    FAILED
}
