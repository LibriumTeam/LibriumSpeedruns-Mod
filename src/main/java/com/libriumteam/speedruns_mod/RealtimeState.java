package com.libriumteam.speedruns_mod;

/** Stable connection states used by the in-game diagnostics and reconnect policy. */
public enum RealtimeState {
    CONNECTED("Подключено к LibriumHub", "Соединение активно"),
    CONNECTING("Подключение к LibriumHub…", "Подключаемся"),
    RECONNECTING("Связь потеряна. Восстанавливаем соединение…", "Повторная попытка"),
    DISCONNECTED("Не удалось подключиться к LibriumHub", "Повторить"),
    AUTH_EXPIRED("Требуется повторная привязка", "Привязать аккаунт"),
    DEVICE_REVOKED("Доступ этого устройства отозван", "Авторизоваться"),
    SESSION_SUPERSEDED("Другой Minecraft-клиент использует подключение", "Подключить этот клиент"),
    SYNC_FAILED("Не удалось обновить задание", "Повторить"),
    MANUAL_SYNC("Автообновление недоступно. Обновите задание вручную.", "Повторить"),
    INCOMPATIBLE_CLIENT("Необходимо обновить мод", "Инструкция по обновлению");

    private final String message;
    private final String action;

    RealtimeState(String message, String action) {
        this.message = message;
        this.action = action;
    }

    public String message() {
        return message;
    }

    public String action() {
        return action;
    }

    public static RealtimeState handshakeFallback(int status) {
        return switch (status) {
            case 404, 405 -> MANUAL_SYNC;
            case 426 -> INCOMPATIBLE_CLIENT;
            default -> null;
        };
    }

    public boolean canRetry() {
        return this == DISCONNECTED || this == SYNC_FAILED || this == MANUAL_SYNC;
    }
}
