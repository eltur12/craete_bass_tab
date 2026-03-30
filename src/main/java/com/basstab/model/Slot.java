package com.basstab.model;

import lombok.Data;
import lombok.RequiredArgsConstructor;

@Data
@RequiredArgsConstructor
public class Slot {
    private final Token  tok;
    private final double gi;
    private final boolean tied;
    private int cx;
}
