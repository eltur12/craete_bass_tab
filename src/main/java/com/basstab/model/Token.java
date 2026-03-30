package com.basstab.model;

import lombok.Data;

@Data
public class Token {
    private String type     = "note";
    private boolean rest    = false;
    private boolean ghost   = false;
    private boolean stac    = false;
    private boolean dotted  = false;
    private boolean tieDot  = false;
    private int     string  = 2;
    private int     fret    = 0;
    private int     dur     = 4;
    private String  sp          = null;
    private String  hl          = null;
    private String  glissPre    = null;
    private String  glissPost   = null;
    private Integer tieDur      = null;

    public Token copy() {
        Token t = new Token();
        t.type      = this.type;
        t.rest      = this.rest;
        t.ghost     = this.ghost;
        t.stac      = this.stac;
        t.dotted    = this.dotted;
        t.tieDot    = this.tieDot;
        t.string    = this.string;
        t.fret      = this.fret;
        t.dur       = this.dur;
        t.sp        = this.sp;
        t.hl        = this.hl;
        t.glissPre  = this.glissPre;
        t.glissPost = this.glissPost;
        t.tieDur    = this.tieDur;
        return t;
    }
}
