package com.basstab.model;

import lombok.Data;
import java.util.ArrayList;
import java.util.List;

@Data
public class Measure {
    private String chord   = "";
    private String rawCode = "";
    private List<List<String>> groups = new ArrayList<>();
}
