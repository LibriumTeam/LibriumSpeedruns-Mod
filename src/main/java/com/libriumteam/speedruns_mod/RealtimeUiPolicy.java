package com.libriumteam.speedruns_mod;

/** Pure decision rules for how a network event may affect the Minecraft UI. */
public final class RealtimeUiPolicy {
    public enum ScreenContext { TITLE, GAMEPLAY, RUN_SCREEN, LIBRIUM_MENU, OTHER }
    public enum AssignmentReaction { OPEN_RUN_SCREEN, UPDATE_IN_PLACE, HUD_NOTIFICATION, STORE_ONLY }
    public enum CommandReaction { REJECT, OPEN_RUN_SCREEN, NOTIFY }

    private RealtimeUiPolicy() {}

    public static AssignmentReaction onAssignment(ScreenContext screen, boolean runAlreadyActive) {
        if (runAlreadyActive) return AssignmentReaction.STORE_ONLY;
        return switch (screen) {
            case TITLE -> AssignmentReaction.OPEN_RUN_SCREEN;
            case RUN_SCREEN -> AssignmentReaction.UPDATE_IN_PLACE;
            case LIBRIUM_MENU -> AssignmentReaction.UPDATE_IN_PLACE;
            case GAMEPLAY -> AssignmentReaction.HUD_NOTIFICATION;
            case OTHER -> AssignmentReaction.STORE_ONLY;
        };
    }

    public static CommandReaction onOpenCommand(ScreenContext screen, boolean hasCurrentRun) {
        if (!hasCurrentRun) return CommandReaction.REJECT;
        return switch (screen) {
            case TITLE, RUN_SCREEN, LIBRIUM_MENU -> CommandReaction.OPEN_RUN_SCREEN;
            case GAMEPLAY, OTHER -> CommandReaction.NOTIFY;
        };
    }
}
