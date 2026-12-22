package com.knj.keyweave.bridge;

oneway interface IStylusListener {

    void onStylusChanged(in long[] snapshot) = 1;
}
