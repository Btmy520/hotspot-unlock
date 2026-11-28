package com.btmy.wifi7hotspot;

/**
 * Two separate 5 GHz request links; these identifiers are not driver-assigned MLO link IDs.
 * 中文：两条独立的 5 GHz 请求链路参数模型，其标识并非驱动分配的 MLO 链路 ID。
 */
public final class MloExperimentRequest {
    /**
     * Validated primary channels and bandwidths (MHz) for request links A and B.
     * 中文：请求链路 A 与链路 B 经过校验的主信道与带宽（MHz）。
     */
    public final int channelA, widthA, channelB, widthB;
    /**
     * Parses and validates channel and bandwidth inputs for links A and B.
     * 中文：解析并校验链路 A 与链路 B 的信道和带宽输入。
     */
    public MloExperimentRequest(String channelA, String widthA, String channelB, String widthB) {
        this.channelA = channel(channelA);
        this.widthA = width(widthA);
        this.channelB = channel(channelB);
        this.widthB = width(widthB);
    }
    /**
     * Builds the validated wifi7core subcommand for the given operation ("plan" or "preflight").
     * 中文：为指定操作（"plan" 或 "preflight"）构造经过参数校验的 wifi7core 子命令。
     */
    public String command(String operation) {
        if (!"plan".equals(operation) && !"preflight".equals(operation)) throw new IllegalArgumentException("Invalid operation");
        // Only validated integers and a fixed operation enter the shell command.
        return "mlo-experiment " + operation + " --link-a-channel " + channelA + " --link-a-width " + widthA
                + " --link-b-channel " + channelB + " --link-b-width " + widthB + " --json";
    }
    static boolean isChannel(int value) {
        return (value >= 36 && value <= 64 && value % 4 == 0)
                || (value >= 100 && value <= 144 && value % 4 == 0)
                || (value >= 149 && value <= 165 && (value - 149) % 4 == 0);
    }
    private static int channel(String value) {
        int result = number(value);
        if (!isChannel(result)) throw new IllegalArgumentException("Invalid channel");
        return result;
    }
    private static int width(String value) {
        int result = number(value);
        if (result != 20 && result != 40 && result != 80 && result != 160) throw new IllegalArgumentException("Invalid width");
        return result;
    }
    private static int number(String value) {
        if (value == null || !value.matches("[0-9]{1,3}")) throw new IllegalArgumentException("Invalid number");
        return Integer.parseInt(value);
    }
}
