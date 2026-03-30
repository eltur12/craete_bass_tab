package com.basstab.model;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import java.util.List;

@Data
@RequiredArgsConstructor
public class ParseResult {
    private final List<Measure>   measures;
    private final List<Object[]>  rowGroups;
}
