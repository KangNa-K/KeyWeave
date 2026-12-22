package com.knj.keyweave.bridge;

oneway interface IInputProbeListener {
    void onUpdate(String message, boolean finished) = 1;
}
