package com.knj.keyweave.bridge;
import com.knj.keyweave.bridge.IStylusListener;
import com.knj.keyweave.bridge.IInputProbeListener;

interface IKeyInjection {
    const int KEY_OUTPUT_FAILED = 0;
    const int KEY_OUTPUT_SENT = 1;
    // The key is already held or repeated by another mapping.
    const int KEY_OUTPUT_SHARED = 2;

    void destroy() = 16777114;
    boolean attachClient(IBinder client) = 1;
    boolean isReady() = 2;
    int press(long owner, in int[] keyCodes, int targetUid) = 3;
    int repeat(long owner, int repeatCount, int flags) = 17;
    boolean release(long owner, boolean sendKeyUps) = 6;
    int tap(long owner, in int[] keyCodes, int targetUid,
            @nullable IBinder triggerProbe, int triggerSlot, long triggerAtNanos) = 18;
    boolean releaseAll() = 5;
    boolean listenStylus(IStylusListener listener) = 7;
    void unlistenStylus(IStylusListener listener) = 8;
    long[] readStylusSnapshot() = 9;
    boolean startInputProbe(IBinder client, String descriptor, String deviceName, int vendorId,
                            int productId, IInputProbeListener listener) = 10;
    void stopInputProbe(IInputProbeListener listener) = 11;
    boolean startWheels(IBinder client, String descriptor, String deviceName, int vendorId,
                        int productId, IInputProbeListener listener) = 12;
    boolean startGyro(IBinder client, String descriptor, String deviceName, int vendorId,
                      int productId, IInputProbeListener listener) = 13;
    void stopGyro(IInputProbeListener listener) = 14;
    boolean startStick(IBinder client, String descriptor, String deviceName, int vendorId,
                       int productId, IInputProbeListener listener) = 15;
    void stopStick(IInputProbeListener listener) = 16;
    boolean startJoyConRumble(IBinder client, String descriptor, String deviceName, int vendorId,
                              int productId, int runtimeId, IInputProbeListener listener) = 19;
    boolean pulseJoyCon(IBinder client, IInputProbeListener listener, int lowAmplitudeCode, int highAmplitudeCode,
                        int durationMs, long requestedAtMs) = 20;
    void cancelJoyConRumble(IBinder client, IInputProbeListener listener) = 21;
    void stopJoyConRumble(IBinder client, IInputProbeListener listener) = 22;
    void configureJoyConSleep(IBinder client, IInputProbeListener listener, int runtimeId,
                              int idleMinutes, boolean inUse) = 23;
    boolean beginMouseDrag(IBinder token, int targetUid, float x, float y, int button) = 24;
    boolean moveMouseDrag(IBinder token, float x, float y) = 25;
    boolean endMouseDrag(IBinder token, boolean cancel) = 26;
    int readJoyConBatteryStatus(IBinder client, String descriptor, String deviceName,
                                int vendorId, int productId, int runtimeId) = 27;
    // Status byte and battery millivolts. Voltage is -1 when unavailable.
    @nullable int[] readJoyConBatterySample(IBinder client, String descriptor, String deviceName,
                                           int vendorId, int productId, int runtimeId) = 28;
}
