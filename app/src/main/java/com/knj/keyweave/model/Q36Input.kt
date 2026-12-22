package com.knj.keyweave.model

// Positions follow the Q36 artwork and its existing calibration order.
internal fun q36ControlForSlot(slot: Int): InputControl.Key? = when (slot) {
    1 -> InputControl.Key(19, 544)
    2 -> InputControl.Key(20, 545)
    3 -> InputControl.Key(21, 546)
    4 -> InputControl.Key(22, 547)
    5 -> InputControl.Key(96, 304)
    6 -> InputControl.Key(97, 305)
    7 -> InputControl.Key(99, 307)
    8 -> InputControl.Key(100, 308)
    9 -> InputControl.Key(102, 310)
    10 -> InputControl.Key(103, 311)
    11 -> InputControl.Key(104, 312)
    12 -> InputControl.Key(105, 313)
    13 -> InputControl.Key(109, 314)
    14 -> InputControl.Key(108, 315)
    15 -> InputControl.Key(106, 317)
    16 -> InputControl.Key(110, 316)
    else -> null
}

internal fun HidSettings.q36SignalForSlot(slot: Int): InputControl.Key? =
    bindings.firstOrNull { it.slot == slot }?.signal ?: q36ControlForSlot(slot)
