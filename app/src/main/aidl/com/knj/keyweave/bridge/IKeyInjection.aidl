package com.knj.keyweave.bridge;
import com.knj.keyweave.bridge.IStylusListener;
import com.knj.keyweave.bridge.IInputProbeListener;

interface IKeyInjection {
    void destroy() = 16777114;
    boolean attachClient(IBinder client) = 1;
    boolean isReady() = 2;
    boolean press(long owner, in int[] keyCodes, int targetUid) = 3;
    boolean repeat(long owner, int repeatCount, int flags) = 17;
    boolean release(long owner, boolean sendKeyUps) = 6;
    boolean tap(long owner, in int[] keyCodes, int targetUid,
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
    boolean pulseJoyCon(IBinder client, IInputProbeListener listener, int intensity,
                        int durationMs, long requestedAtMs) = 20;
    void cancelJoyConRumble(IBinder client, IInputProbeListener listener) = 21;
    void stopJoyConRumble(IBinder client, IInputProbeListener listener) = 22;
}
