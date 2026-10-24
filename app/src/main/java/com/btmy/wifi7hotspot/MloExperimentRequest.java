package com.btmy.wifi7hotspot;

/** Two separate request links; these identifiers are not driver-assigned MLO link IDs. */
public final class MloExperimentRequest {
    public final int channelA, widthA, channelB, widthB;
    public MloExperimentRequest(String channelA, String widthA, String channelB, String widthB) {
        this.channelA = channel(channelA);
        this.widthA = width(widthA);
        this.channelB = channel(channelB);
        this.widthB = width(widthB);
    }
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
