package com.btmy.wifi7hotspot;

/**
 * Fixed-action request for the root-private MLO control script; accepts no user text.
 * 中文：用于 Root 私有 MLO 控制脚本的固定动作请求，不接受任意用户输入文本。
 */
public final class MloActivationRequest {
    /**
     * Fixed MLO control actions supported by {@link #SCRIPT}.
     * 中文：{@link #SCRIPT} 支持的固定 MLO 控制动作枚举。
     */
    public enum Action {
        /** Starts the single-link AP MLD with a 120 s timeout. 中文：启动单链路 AP MLD，超时 120 秒。 */
        START("start", 120000L),
        /** Stops the AP MLD and restores baseline with a 60 s timeout. 中文：停止 AP MLD 并恢复基线，超时 60 秒。 */
        STOP("stop", 60000L),
        /** Queries current AP MLD status with a 30 s timeout. 中文：查询当前 AP MLD 状态，超时 30 秒。 */
        STATUS("status", 30000L);

        final String key;
        final long timeoutMs;

        Action(String key, long timeoutMs) {
            this.key = key;
            this.timeoutMs = timeoutMs;
        }
    }

    /** Absolute path to the root-private MLO control script. 中文：Root 私有 MLO 控制脚本的绝对路径。 */
    public static final String SCRIPT = "/data/adb/hu-mlo/mlo-control.sh";
    /** Fixed action selected for this request. 中文：当前请求选定的固定动作。 */
    public final Action action;

    /**
     * Creates an MLO activation request for the specified non-null action.
     * 中文：使用指定的非空动作创建 MLO 激活请求。
     */
    public MloActivationRequest(Action action) {
        if (action == null) throw new IllegalArgumentException("Missing MLO action");
        this.action = action;
    }

    /**
     * Builds the shell command using only the fixed script path and enum key.
     * 中文：仅使用固定脚本路径与枚举键值构造要发送到 Root Shell 的命令。
     */
    public String command() {
        return SCRIPT + " " + action.key;
    }

    /**
     * Returns the execution timeout in milliseconds for this action.
     * 中文：返回该动作的执行超时时间（毫秒）。
     */
    public long timeoutMs() {
        return action.timeoutMs;
    }
}
