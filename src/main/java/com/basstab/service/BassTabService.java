package com.basstab.service;

import com.basstab.model.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.regex.*;

/**
 * Bass Tab 악보 생성 서비스.
 * 파싱 → 렌더링(Java2D) → PDF 바이트 배열 반환.
 */
@Service
public class BassTabService {

    // ── 색상 ──
    private static final Color BG_TOP   = new Color(24, 21,  36);
    private static final Color BG_BOT   = new Color(36, 31,  54);
    private static final Color CARD_BDR = new Color(42, 38,  58);
    private static final Color STAFF_LN = new Color(55, 50,  75);
    private static final Color BAR_LN   = new Color(90, 82, 115);
    private static final Color W        = new Color(235,230,245);
    private static final Color ACC      = new Color(255,195, 55);
    private static final Color DIM_TXT  = new Color(120,110,150);
    private static final Color MNUM_CLR = new Color( 60, 55,  80);
    private static final Color MNUM_TXT = new Color(160,150,185);
    private static final Color[] STRING_COLORS = {
        new Color(200, 190,  10),
        new Color(140, 215,  20),
        new Color( 20, 160, 100),
        new Color(  5,  80,  40),
    };

    // ── 레이아웃 ──
    private static final int PW = 1800, PH = 2200;
    private static final int NR = 11, SG = 22, BH = 5, ROW_H = 20;
    private static final int MARGIN_X = 80, MARGIN_TOP = 160;
    private static final int STAFF_W = PW - MARGIN_X * 2;
    private static final int MEASURES_PER_ROW = 4;
    private static final int ROW_H_STAFF = 290, NOTE_GAP = 115, BY_OFFSET = 120;

    private static final String FONT_REGULAR = "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc";
    private static final String FONT_BOLD    = "/usr/share/fonts/opentype/noto/NotoSansCJK-Black.ttc";

    private static final Map<String, Font> fontCache = new HashMap<>();
    private static final Map<Integer, BufferedImage> restImageCache = new HashMap<>();

    // ── Public API ──────────────────────────────────────────

    /** 악보 코드를 PDF 바이트 배열로 변환 */
    public byte[] generatePdf(String scoreText, String title) throws IOException {
        ParseResult result = parseScore(scoreText);
        List<BufferedImage> pages = renderScore(result, title);
        return toPdfBytes(pages);
    }

    /** 악보 코드를 PNG 바이트 배열로 변환 (첫 페이지) */
    public byte[] generatePng(String scoreText, String title) throws IOException {
        ParseResult result = parseScore(scoreText);
        List<BufferedImage> pages = renderScore(result, title);
        if (pages.isEmpty()) return new byte[0];
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(pages.get(0), "PNG", baos);
        return baos.toByteArray();
    }

    /** 악보 코드를 PNG 바이트 배열로 변환 (지정 페이지, 0-indexed) */
    public byte[] generatePng(String scoreText, String title, int pageIndex) throws IOException {
        ParseResult result = parseScore(scoreText);
        List<BufferedImage> pages = renderScore(result, title);
        if (pageIndex >= pages.size()) throw new IllegalArgumentException("페이지 번호 초과");
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(pages.get(pageIndex), "PNG", baos);
        return baos.toByteArray();
    }

    /** 마디 수만 빠르게 반환 */
    public int countMeasures(String scoreText) {
        return parseScore(scoreText).getMeasures().size();
    }

    /** 행(row) 수 반환 */
    public int countRows(String scoreText) {
        return buildRows(parseScore(scoreText)).size();
    }

    /** 특정 행(rowIndex, 0-indexed)을 PNG 바이트 배열로 반환 */
    public byte[] generateRowPng(String scoreText, String title, int rowIndex) throws IOException {
        ParseResult result = parseScore(scoreText);
        List<List<Measure>> rows = buildRows(result);
        if (rowIndex >= rows.size()) {
            throw new IllegalArgumentException("행 번호 초과");
        }

        int measureOffset = 0;
        for (int i = 0; i < rowIndex; i++) {
            measureOffset += rows.get(i).size();
        }

        List<Measure> row = rows.get(rowIndex);
        BufferedImage img = makeRowBg();
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,      RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int by = BY_OFFSET;
        int n  = row.size();
        int mw = PW / n;

        for (int mi = 0; mi < n; mi++) {
            Measure meas = row.get(mi);
            int bx = mi * mw;
            int w  = (mi < n - 1) ? mw : PW - bx;
            int measureIdx = measureOffset + mi + 1;
            // 첫 행의 첫 마디에만 왼쪽 바 라인 표시 (행 경계 중복 방지)
            boolean showLeftBar = (rowIndex == 0 && mi == 0);

            drawStaff(g, bx, by, w, showLeftBar);
            drawMeasureNum(g, bx, by, measureIdx);

            if (!meas.getChord().isEmpty()) {
                drawLeft(g, meas.getChord(), bx + 8, by - 30, getFont(17, true), ACC);
            }

            if (!meas.getRawCode().isEmpty()) {
                String[] rls = meas.getRawCode().split("\n");
                List<String> stripped = new ArrayList<>();
                for (String l : rls) {
                    if (!l.strip().isEmpty()) {
                        stripped.add(l.strip());
                    }
                }
                String raw = String.join(" ", stripped).replaceAll("\\s+", "").replace("|", " | ");
                drawLeft(g, raw, bx + 8, by + 3 * SG + 72, getFont(9, false), DIM_TXT);
            }

            renderMeasure(g, meas, bx, by, w);
        }

        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "PNG", baos);
        return baos.toByteArray();
    }

    // ── 파서 ────────────────────────────────────────────────

    public ParseResult parseScore(String text) {
        List<Measure>  measures  = new ArrayList<>();
        List<Object[]> rowGroups = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            if (i + 1 < text.length() && text.charAt(i) == '[' && text.charAt(i + 1) == '[') {
                int j = i + 1;
                List<String> subs = new ArrayList<>();
                Integer segStart = null; int depth = 0;
                while (j < text.length()) {
                    char c = text.charAt(j);
                    if (depth == 0) {
                        if (c == '[') { segStart = j + 1; depth = 1; j++; }
                        else if (c == ']') { j++; break; }
                        else j++;
                    } else {
                        if (c == ']') { subs.add(text.substring(segStart, j)); segStart = null; depth = 0; j++; }
                        else j++;
                    }
                }
                List<Integer> idxs = new ArrayList<>();
                for (String sb : subs) { int idx = measures.size(); measures.add(parseBlock(sb)); idxs.add(idx); }
                if (!idxs.isEmpty()) rowGroups.add(new Object[]{"forced", idxs.stream().mapToInt(x -> x).toArray()});
                i = j;
            } else if (text.charAt(i) == '[') {
                int j = i + 1;
                while (j < text.length() && text.charAt(j) != ']') j++;
                String inner = text.substring(i + 1, j);
                if (!inner.contains("[")) {
                    int idx = measures.size(); measures.add(parseBlock(inner));
                    rowGroups.add(new Object[]{"free", idx});
                }
                i = j + 1;
            } else {
                i++;
            }
        }
        return new ParseResult(measures, rowGroups);
    }

    private Measure parseBlock(String inner) {
        Measure meas = new Measure();
        List<String> noteParts = new ArrayList<>();
        for (String l : inner.strip().split("\n")) {
            String ls = l.strip();
            if (ls.isEmpty()) continue;
            if (ls.matches("^[A-Ga-g#b][^\\d,]*$")) meas.setChord(ls);
            else noteParts.add(ls);
        }
        meas.setRawCode(String.join("\n", noteParts));
        String noteStr = String.join(" ", noteParts).replaceAll("\\s+", " ").strip();
        for (String rg : noteStr.split("\\|")) {
            rg = rg.strip(); if (rg.isEmpty()) continue;
            List<String> grp = new ArrayList<>();
            for (String tk : rg.split("_")) if (!tk.strip().isEmpty()) grp.add(tk.strip());
            meas.getGroups().add(grp);
        }
        return meas;
    }

    private Token parseToken(String raw) {
        raw = raw.strip();
        Token base = new Token();
        if ("H".equals(raw) || "SL".equals(raw)) { base.setType("hl"); base.setHl(raw); return base; }
        Matcher m = Pattern.compile("^R(\\d+)(\\.?)$").matcher(raw);
        if (m.matches()) {
            base.setRest(true); base.setDur(Integer.parseInt(m.group(1)));
            base.setDotted(".".equals(m.group(2))); return base;
        }
        String t = raw;
        if (!t.isEmpty() && (t.charAt(0) == '/' || t.charAt(0) == '\\')) {
            base.setGlissPre(String.valueOf(t.charAt(0))); t = t.substring(1);
        }
        while (!t.isEmpty() && "*SP".indexOf(t.charAt(0)) >= 0) {
            char c = t.charAt(0); t = t.substring(1);
            if (c == '*') base.setStac(true);
            else if (c == 'S') base.setSp("S");
            else if (c == 'P') base.setSp("P");
        }
        m = Pattern.compile("^(\\d+),(X|\\d+),(\\d+)(\\.?)~(\\d+)(\\.?)([/\\\\]?)$",
                Pattern.CASE_INSENSITIVE).matcher(t);
        if (m.matches()) {
            base.setString(Integer.parseInt(m.group(1)));
            String fr = m.group(2).toUpperCase();
            if ("X".equals(fr)) base.setGhost(true); else base.setFret(Integer.parseInt(fr));
            base.setDur(Integer.parseInt(m.group(3))); base.setDotted(".".equals(m.group(4)));
            base.setTieDur(Integer.parseInt(m.group(5))); base.setTieDot(".".equals(m.group(6)));
            if (!m.group(7).isEmpty()) base.setGlissPost(m.group(7));
            return base;
        }
        m = Pattern.compile("^(\\d+),(X|\\d+),(\\d+)(\\.?)([/\\\\]?)$",
                Pattern.CASE_INSENSITIVE).matcher(t);
        if (m.matches()) {
            base.setString(Integer.parseInt(m.group(1)));
            String fr = m.group(2).toUpperCase();
            if ("X".equals(fr)) base.setGhost(true); else base.setFret(Integer.parseInt(fr));
            base.setDur(Integer.parseInt(m.group(3))); base.setDotted(".".equals(m.group(4)));
            if (!m.group(5).isEmpty()) base.setGlissPost(m.group(5));
        }
        return base;
    }

    private List<Slot> expandToSlots(List<List<String>> groups) {
        List<Slot> expanded = new ArrayList<>();
        for (int gi = 0; gi < groups.size(); gi++) {
            for (String ts : groups.get(gi)) {
                Token tok = parseToken(ts);
                expanded.add(new Slot(tok, gi, false));
                if ("note".equals(tok.getType()) && tok.getTieDur() != null) {
                    Token tied = tok.copy();
                    tied.setDur(tok.getTieDur()); tied.setDotted(tok.isTieDot());
                    tied.setTieDur(null); tied.setTieDot(false);
                    tied.setStac(false); tied.setSp(null); tied.setGhost(false);
                    expanded.add(new Slot(tied, gi + 0.5, true));
                }
            }
        }
        return expanded;
    }

    // ── 렌더링 ──────────────────────────────────────────────

    private List<BufferedImage> renderScore(ParseResult result, String title) {
        // rows 구성
        List<List<Measure>> rows = buildRows(result);

        // 페이지 분배
        List<List<List<Measure>>> pagesData = new ArrayList<>();
        List<List<Measure>> cur = new ArrayList<>(); int rowY = MARGIN_TOP;
        for (List<Measure> row : rows) {
            if (rowY + ROW_H_STAFF > PH - 80) { pagesData.add(cur); cur = new ArrayList<>(); rowY = MARGIN_TOP; }
            cur.add(row); rowY += ROW_H_STAFF;
        }
        if (!cur.isEmpty()) pagesData.add(cur);
        int totalPages = pagesData.size();

        List<BufferedImage> pages = new ArrayList<>();
        int measureIdx = 0;

        for (int pageNum = 1; pageNum <= totalPages; pageNum++) {
            List<List<Measure>> pageRows = pagesData.get(pageNum - 1);
            BufferedImage img = makeBg();
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,      RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            drawHeader(g, title);
            rowY = MARGIN_TOP;

            for (List<Measure> row : pageRows) {
                int n = row.size(); int by = rowY + BY_OFFSET; int mw = STAFF_W / n;
                for (int mi = 0; mi < n; mi++) {
                    Measure meas = row.get(mi);
                    int bx = MARGIN_X + mi * mw;
                    int w  = (mi < n - 1) ? mw : (MARGIN_X + STAFF_W) - bx;
                    measureIdx++;
                    drawStaff(g, bx, by, w, mi == 0);
                    drawMeasureNum(g, bx, by, measureIdx);

                    if (!meas.getChord().isEmpty())
                        drawLeft(g, meas.getChord(), bx + 8, by - 30, getFont(17, true), ACC);

                    if (!meas.getRawCode().isEmpty()) {
                        String[] rls = meas.getRawCode().split("\n");
                        List<String> stripped = new ArrayList<>();
                        for (String l : rls) if (!l.strip().isEmpty()) stripped.add(l.strip());
                        String raw = String.join(" ", stripped).replaceAll("\\s+", "").replace("|", " | ");
                        drawLeft(g, raw, bx + 8, by + 3 * SG + 72, getFont(9, false), DIM_TXT);
                    }

                    renderMeasure(g, meas, bx, by, w);
                }
                rowY += ROW_H_STAFF;
            }

            drawFooter(g, pageNum, totalPages);
            g.dispose();
            pages.add(img);
        }
        return pages;
    }

    private void flushFree(List<List<Measure>> rows, List<Measure> freeBuf) {
        for (int k = 0; k < freeBuf.size(); k += MEASURES_PER_ROW)
            rows.add(new ArrayList<>(freeBuf.subList(k, Math.min(k + MEASURES_PER_ROW, freeBuf.size()))));
        freeBuf.clear();
    }

    private List<List<Measure>> buildRows(ParseResult result) {
        List<Measure>  measures  = result.getMeasures();
        List<Object[]> rowGroups = result.getRowGroups();
        List<List<Measure>> rows = new ArrayList<>();

        if (rowGroups == null || rowGroups.isEmpty()) {
            for (int i = 0; i < measures.size(); i += MEASURES_PER_ROW) {
                rows.add(new ArrayList<>(measures.subList(i, Math.min(i + MEASURES_PER_ROW, measures.size()))));
            }
        } else {
            List<Measure> freeBuf = new ArrayList<>();
            for (Object[] rg : rowGroups) {
                if ("forced".equals(rg[0])) {
                    flushFree(rows, freeBuf);
                    List<Measure> row = new ArrayList<>();
                    for (int idx : (int[]) rg[1]) {
                        row.add(measures.get(idx));
                    }
                    rows.add(row);
                } else {
                    freeBuf.add(measures.get((int) rg[1]));
                    if (freeBuf.size() == MEASURES_PER_ROW) {
                        flushFree(rows, freeBuf);
                    }
                }
            }
            flushFree(rows, freeBuf);
        }
        return rows;
    }

    private BufferedImage makeRowBg() {
        BufferedImage img = new BufferedImage(PW, ROW_H_STAFF, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(BG_TOP);
        g.fillRect(0, 0, PW, ROW_H_STAFF);
        g.dispose();
        return img;
    }

    private void renderMeasure(Graphics2D g, Measure meas, int bx, int by, int w) {
        List<Slot> expanded  = expandToSlots(meas.getGroups());
        List<Slot> noteSlots = new ArrayList<>();
        for (Slot e : expanded) if ("note".equals(e.getTok().getType())) noteSlots.add(e);
        int noteCount = noteSlots.size();

        int PAD = 45, usable = w - PAD * 2;
        int spacing = noteCount > 1 ? usable / Math.max(noteCount - 1, 1) : usable;
        spacing = Math.min(spacing, NOTE_GAP);
        int startCx = bx + (w - spacing * (noteCount - 1)) / 2;
        int[] positions = new int[noteCount];
        for (int pi = 0; pi < noteCount; pi++) positions[pi] = startCx + pi * spacing;
        int ni = 0;
        for (Slot e : expanded) if ("note".equals(e.getTok().getType())) e.setCx(positions[ni++]);

        int sb = getSb(by), B_BOT = sb - BH, B_TOP = B_BOT - BH - 5;

        // HL 처리
        Map<Double, List<Slot>> giMap = new LinkedHashMap<>();
        for (Slot e : expanded) giMap.computeIfAbsent(e.getGi(), k -> new ArrayList<>()).add(e);
        Set<Double> procGi = new HashSet<>();

        for (Slot e : expanded) {
            double gi = e.getGi(); if (procGi.contains(gi)) continue;
            int giInt = (int) gi;
            if (gi == giInt && giInt < meas.getGroups().size()) {
                List<String> orig = meas.getGroups().get(giInt);
                List<Token> pOrig = new ArrayList<>(); for (String t2 : orig) pOrig.add(parseToken(t2));
                List<Token> hlToks = new ArrayList<>(), nToks = new ArrayList<>();
                for (Token p : pOrig) { if ("hl".equals(p.getType())) hlToks.add(p); else nToks.add(p); }
                if (!hlToks.isEmpty() && nToks.size() >= 2) {
                    procGi.add(gi);
                    List<Slot> noteEs = new ArrayList<>();
                    for (Slot e2 : giMap.get(gi)) if ("note".equals(e2.getTok().getType())) noteEs.add(e2);
                    if (noteEs.size() < 2) continue;
                    Token t0 = nToks.get(0), t1 = nToks.get(1);
                    drawHl(g, noteEs.get(0).getCx(), noteEs.get(1).getCx(),
                            sy(by, t0.getString()), sy(by, t1.getString()),
                            hlToks.get(0).getHl(), t0.getSp(), t1.getSp(),
                            t0.isStac(), t1.isStac(), t0.getString(), by);
                }
            }
        }

        // 빔 대상
        Set<Slot> beamed = new HashSet<>();
        for (int pi = 0; pi < noteSlots.size() - 1; pi++) {
            Slot es = noteSlots.get(pi), nextE = noteSlots.get(pi + 1);
            Token tok = es.getTok(), t1 = nextE.getTok();
            boolean canBeam = !(tok.getTieDur() != null && nextE.isTied())
                    && ((int) es.getGi() == (int) nextE.getGi())
                    && (tok.getDur() == 8 || tok.getDur() == 16)
                    && (t1.getDur() == 8 || t1.getDur() == 16)
                    && !tok.isRest() && !t1.isRest();
            if (canBeam) { beamed.add(es); beamed.add(nextE); }
        }

        // 1패스: 원+줄기
        for (Slot e : expanded) {
            if (!"note".equals(e.getTok().getType())) continue;
            Token tok = e.getTok(); int cx = e.getCx();
            if (beamed.contains(e)) {
                if (!tok.isRest()) {
                    int s = tok.getString(); int ny_ = sy(by, s);
                    nc(g, cx, ny_, tok.getFret(), s, tok.isGhost(), e.isTied());
                    stm(g, cx, ny_, getSb(by), s);
                    if (tok.getGlissPre() != null || tok.getGlissPost() != null)
                        drawGliss(g, cx, ny_, s, tok.getGlissPre(), tok.getGlissPost());
                    drawSyms(g, cx, by, s, tok.isStac(), tok.getSp());
                }
            } else {
                if (tok.isRest() || !e.isTied()) {
                    renderSingle(g, cx, by, tok);
                } else {
                    renderTiedNote(g, cx, by, tok);
                }
            }
        }

        // 2패스: 빔+타이
        for (int pi = 0; pi < noteSlots.size(); pi++) {
            Slot e = noteSlots.get(pi); Token tok = e.getTok(); int cx = e.getCx();
            Slot nextE = pi + 1 < noteSlots.size() ? noteSlots.get(pi + 1) : null;
            if (tok.getTieDur() != null && nextE != null && nextE.isTied())
                drawTieArc(g, cx, nextE.getCx(), sy(by, tok.getString()), tok.getString());
            if (nextE == null) continue;
            Token t1 = nextE.getTok();
            boolean canBeam = !(tok.getTieDur() != null && nextE.isTied())
                    && ((int) e.getGi() == (int) nextE.getGi())
                    && (tok.getDur() == 8 || tok.getDur() == 16)
                    && (t1.getDur() == 8 || t1.getDur() == 16)
                    && !tok.isRest() && !t1.isRest();
            if (!canBeam) continue;
            int cx1 = nextE.getCx(), gap = cx1 - cx, SHORT = gap / 2, DOT_R = 3;
            int dg = Math.max(8, (int)(gap * 0.12));
            boolean hasTied = e.isTied() || nextE.isTied();
            bm(g, cx, cx1, B_BOT, tok.getString());
            if (tok.isDotted() && tok.getDur()==8 && t1.getDur()==16) {
                int ts = Math.max(cx1 - SHORT, cx + NR + dg + DOT_R + 4);
                bm(g, ts, cx1, B_TOP, tok.getString()); dm(g, cx + NR + dg, B_TOP + 3, DOT_R, tok.getString());
            } else if (t1.isDotted() && t1.getDur()==8 && tok.getDur()==16) {
                bm(g, cx, cx + SHORT, B_TOP, tok.getString()); dm(g, cx1 + NR + dg, B_TOP + 3, DOT_R, t1.getString());
            } else if (tok.getDur()==16 && t1.getDur()==16 && !hasTied) {
                bm(g, cx, cx1, B_TOP, tok.getString());
            } else if (tok.getDur()==8 && t1.getDur()==16 && !hasTied) {
                bm(g, cx1 - SHORT, cx1, B_TOP, t1.getString());
            }
        }
    }

    // ── 그래픽 헬퍼 ─────────────────────────────────────────

    private BufferedImage makeBg() {
        BufferedImage img = new BufferedImage(PW, PH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        for (int y = 0; y < PH; y++) {
            g.setColor(blend(BG_TOP, BG_BOT, (double) y / PH));
            g.drawLine(0, y, PW, y);
        }
        g.dispose(); return img;
    }

    private Font getFont(int size, boolean bold) {
        return fontCache.computeIfAbsent(size + ":" + bold, k -> {
            try (InputStream is = new FileInputStream(bold ? FONT_BOLD : FONT_REGULAR)) {
                return Font.createFont(Font.TRUETYPE_FONT, is).deriveFont((float) size);
            } catch (Exception e) {
                return new Font("SansSerif", bold ? Font.BOLD : Font.PLAIN, size);
            }
        });
    }

    private Color blend(Color c1, Color c2, double t) {
        return new Color(
            (int)(c1.getRed()   * (1-t) + c2.getRed()   * t),
            (int)(c1.getGreen() * (1-t) + c2.getGreen() * t),
            (int)(c1.getBlue()  * (1-t) + c2.getBlue()  * t));
    }

    private int sy(int by, int s)  { return by + (s - 1) * SG; }
    private int getSb(int by)      { return by + 3 * SG + 50 + BH; }
    private int getHsb(int by)     { return by + 3 * SG + 30; }
    private int symY(int by, int idx, int s) { return by - 28 - idx * ROW_H - (s == 1 ? SG : 0); }
    private int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    private void drawCenter(Graphics2D g, String txt, int cx, int cy, Font f, Color col) {
        g.setFont(f); g.setColor(col);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(txt, cx - fm.stringWidth(txt)/2, cy + fm.getAscent()/2 - fm.getDescent()/2);
    }

    private void drawLeft(Graphics2D g, String txt, int x, int cy, Font f, Color col) {
        g.setFont(f); g.setColor(col);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(txt, x, cy + fm.getAscent()/2);
    }

    private void drawStaff(Graphics2D g, int bx, int by, int w, boolean firstInRow) {
        g.setStroke(new BasicStroke(1));
        for (int i = 0; i < 4; i++) {
            g.setColor(STAFF_LN); g.drawLine(bx, by + i*SG, bx + w, by + i*SG);
        }
        int top = by - 2, bot = by + 3*SG + 2;
        g.setColor(BAR_LN); g.setStroke(new BasicStroke(2));
        if (firstInRow) g.drawLine(bx, top, bx, bot);
        g.drawLine(bx + w, top, bx + w, bot);
        g.setStroke(new BasicStroke(1));
    }

    private void nc(Graphics2D g, int cx, int cy, int fret, int s, boolean ghost, boolean tied) {
        Color scol = STRING_COLORS[clamp(s-1, 0, 3)];
        if (ghost) {
            g.setColor(BG_BOT); g.fillOval(cx-NR, cy-NR, NR*2, NR*2);
            g.setColor(scol); g.setStroke(new BasicStroke(1)); g.drawOval(cx-NR, cy-NR, NR*2, NR*2);
            drawCenter(g, "X", cx, cy, getFont(10, true), scol);
        } else {
            Color fill = new Color(
                (int)(scol.getRed()*0.38+16*0.62),
                (int)(scol.getGreen()*0.38+16*0.62),
                (int)(scol.getBlue()*0.38+16*0.62));
            g.setColor(fill); g.fillOval(cx-NR, cy-NR, NR*2, NR*2);
            g.setColor(scol); g.setStroke(new BasicStroke(3)); g.drawOval(cx-NR, cy-NR, NR*2, NR*2);
            g.setStroke(new BasicStroke(1));
            if (!tied) drawCenter(g, String.valueOf(fret), cx, cy, getFont(10, true), W);
        }
    }

    private void stm(Graphics2D g, int cx, int ny, int sb, int s) {
        g.setColor(blend(STRING_COLORS[clamp(s-1,0,3)], new Color(80,80,100), 0.5));
        g.setStroke(new BasicStroke(2)); g.drawLine(cx, ny+NR, cx, sb); g.setStroke(new BasicStroke(1));
    }

    private void bm(Graphics2D g, int x0, int x1, int y, int s) {
        g.setColor(STRING_COLORS[clamp(s-1,0,3)]); g.fillRect(x0, y, x1-x0, BH);
    }

    private void dm(Graphics2D g, int cx, int cy, int r, int s) {
        g.setColor(STRING_COLORS[clamp(s-1,0,3)]); g.fillOval(cx-r, cy-r, r*2, r*2);
    }

    private double[] bezierN(double[][] cp, double t) {
        double[][] pts = new double[cp.length][2];
        for (int i=0;i<cp.length;i++){pts[i][0]=cp[i][0];pts[i][1]=cp[i][1];}
        while (pts.length>1) {
            double[][] n=new double[pts.length-1][2];
            for(int j=0;j<n.length;j++){n[j][0]=(1-t)*pts[j][0]+t*pts[j+1][0];n[j][1]=(1-t)*pts[j][1]+t*pts[j+1][1];}
            pts=n;
        }
        return pts[0];
    }

    private void flagFancy(Graphics2D g, int cx, int sb, int n, boolean dotted, int s) {
        Color scol = STRING_COLORS[clamp(s-1,0,3)];
        double L = 0.78; int GAP = (int)(13*L);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        for (int i=0;i<n;i++) {
            double sc = i==0?1.0:0.88; int base = sb-i*GAP;
            double[][] cp = {{cx,base},{cx+12*sc,base-2*sc*L},{cx+18*sc,base-12*sc*L},
                             {cx+16*sc,base-22*sc*L},{cx+9*sc,base-28*sc*L},{cx+11*sc,base-34*sc*L}};
            int steps=100;
            double[][] out=new double[steps+1][2], in=new double[steps+1][2];
            for(int k=0;k<=steps;k++) out[k]=bezierN(cp,(double)k/steps);
            for(int k=0;k<=steps;k++) {
                double t=(double)k/steps,tt=Math.min(t+0.008,1.0);
                double[] a=bezierN(cp,t),b=bezierN(cp,tt);
                double dx=b[0]-a[0],dy=b[1]-a[1],ln=Math.max(Math.sqrt(dx*dx+dy*dy),0.001);
                double thick=3.2*Math.pow(1-t,2)*sc;
                in[k][0]=a[0]-dy/ln*thick; in[k][1]=a[1]+dx/ln*thick;
            }
            int tot=(steps+1)*2; int[] xs=new int[tot],ys=new int[tot];
            for(int k=0;k<=steps;k++){xs[k]=(int)out[k][0];ys[k]=(int)out[k][1];}
            for(int k=0;k<=steps;k++){xs[steps+1+k]=(int)in[steps-k][0];ys[steps+1+k]=(int)in[steps-k][1];}
            g.setColor(scol); g.fillPolygon(xs,ys,tot);
        }
        if (dotted && n>0) dm(g, cx+22, sb-22, 3, s);
    }

    private BufferedImage loadRestImage(int dur) {
        return restImageCache.computeIfAbsent(dur, d -> {
            String path = "/rest/R" + d + ".png";
            try (InputStream is = getClass().getResourceAsStream(path)) {
                if (is != null) return tintToW(ImageIO.read(is));
            } catch (Exception ignored) {}
            return null;
        });
    }

    /**
     * 검정 심볼 이미지를 W 색상(밝은 흰색)으로 틴팅.
     * 픽셀의 어두운 정도를 알파로 변환하므로 배경(밝음) → 투명, 심볼(어두움) → 불투명 W색.
     */
    private BufferedImage tintToW(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int tr = W.getRed(), tg = W.getGreen(), tb = W.getBlue();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = src.getRGB(x, y);
                int srcAlpha = (argb >> 24) & 0xFF;
                int r = (argb >> 16) & 0xFF;
                int gv = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                int brightness = (r + gv + b) / 3;          // 0=검정, 255=흰색
                int newAlpha = (brightness < 160) ? 255 : 0; // 임계값으로 경계 제거
                out.setRGB(x, y, (newAlpha << 24) | (tr << 16) | (tg << 8) | tb);
            }
        }
        return out;
    }

    private void restDraw(Graphics2D g, int cx, int cy, int dur, boolean dotted) {
        if (dur == 4 || dur == 8 || dur == 16) {
            BufferedImage img = loadRestImage(dur);
            if (img != null) {
                int h = 44, w = (int) Math.round(img.getWidth() * (h / (double) img.getHeight()));
                g.drawImage(img, cx - w / 2, cy - h / 2, w, h, null);
                if (dotted) { g.setColor(W); g.fillOval(cx + w / 2 + 6, cy - 4, 6, 6); }
                return;
            }
        }
        // fallback: dur=1, dur=2 또는 이미지 로드 실패
        g.setColor(W);
        if      (dur==1) g.fillRect(cx-15, cy+2, 30, 7);
        else if (dur==2) g.fillRect(cx-15, cy-9, 30, 7);
        if (dotted) { g.setColor(W); g.fillOval(cx+19, cy-5, 6, 6); }
    }

    private void drawQuadPoly(Graphics2D g, double[] p0, double[] p1, double[] p2, int s, boolean upper) {
        Color scol = STRING_COLORS[clamp(s-1,0,3)];
        int steps=60;
        double[][] out=new double[steps+1][2], in=new double[steps+1][2];
        for(int k=0;k<=steps;k++){double t=(double)k/steps;
            out[k][0]=Math.pow(1-t,2)*p0[0]+2*(1-t)*t*p1[0]+t*t*p2[0];
            out[k][1]=Math.pow(1-t,2)*p0[1]+2*(1-t)*t*p1[1]+t*t*p2[1];}
        for(int k=0;k<=steps;k++){double t=(double)k/steps,tt=Math.min(t+0.01,1.0);
            double ax=Math.pow(1-t,2)*p0[0]+2*(1-t)*t*p1[0]+t*t*p2[0];
            double ay=Math.pow(1-t,2)*p0[1]+2*(1-t)*t*p1[1]+t*t*p2[1];
            double bx=Math.pow(1-tt,2)*p0[0]+2*(1-tt)*tt*p1[0]+tt*tt*p2[0];
            double by_=Math.pow(1-tt,2)*p0[1]+2*(1-tt)*tt*p1[1]+tt*tt*p2[1];
            double dx=bx-ax,dy=by_-ay,ln=Math.max(Math.sqrt(dx*dx+dy*dy),0.001),thick=0.8+(4*t*(1-t))*1.8;
            if(upper){in[k][0]=ax-dy/ln*thick;in[k][1]=ay+dx/ln*thick;}
            else     {in[k][0]=ax+dy/ln*thick;in[k][1]=ay-dx/ln*thick;}}
        int tot=(steps+1)*2; int[] xs=new int[tot],ys=new int[tot];
        for(int k=0;k<=steps;k++){xs[k]=(int)out[k][0];ys[k]=(int)out[k][1];}
        for(int k=0;k<=steps;k++){xs[steps+1+k]=(int)in[steps-k][0];ys[steps+1+k]=(int)in[steps-k][1];}
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(scol); g.fillPolygon(xs,ys,tot);
    }

    private void drawCurve(Graphics2D g, int cx0, int cx1, int ny0, int ny1, int s) {
        int x0=cx0+NR,x1=cx1-NR,mx=(x0+x1)/2;
        double a0,a1,peak;
        if(s<=2){a0=ny0-NR;a1=ny1-NR;peak=Math.min(a0,a1)-SG*1.4;}
        else    {a0=ny0+NR;a1=ny1+NR;peak=Math.max(a0,a1)+SG*1.4;}
        drawQuadPoly(g,new double[]{x0,a0},new double[]{mx,peak},new double[]{x1,a1},s,s<=2);
    }

    private void drawTieArc(Graphics2D g, int cx0, int cx1, int ny, int s) {
        int x0=cx0+NR+2,x1=cx1-NR-2,mx=(x0+x1)/2;
        double a,peak;
        if(s<=2){a=ny-NR;peak=ny-NR-SG*1.2;}else{a=ny+NR;peak=ny+NR+SG*1.2;}
        drawQuadPoly(g,new double[]{x0,a},new double[]{mx,peak},new double[]{x1,a},s,s<=2);
    }

    private void drawGliss(Graphics2D g, int cx, int ny, int s, String pre, String post) {
        Color col = STRING_COLORS[clamp(s-1,0,3)]; int LEN=28,GAP=5,half=LEN/2;
        g.setColor(col); g.setStroke(new BasicStroke(3));
        if(pre!=null){int x1=cx-NR-GAP,x0=x1-LEN; if("/".equals(pre))g.drawLine(x0,ny+half,x1,ny-half); else g.drawLine(x0,ny-half,x1,ny+half);}
        if(post!=null){int x0=cx+NR+GAP,x1=x0+LEN; if("/".equals(post))g.drawLine(x0,ny+half,x1,ny-half); else g.drawLine(x0,ny-half,x1,ny+half);}
        g.setStroke(new BasicStroke(1));
    }

    private void drawSyms(Graphics2D g, int cx, int by, int s, boolean stac, String sp) {
        int row=0;
        if(stac){int sy_=symY(by,row,s);g.setColor(W);g.fillOval(cx-4,sy_-4,8,8);row++;}
        if(sp!=null) drawCenter(g,sp,cx,symY(by,row,s),getFont(13,true),W);
    }

    private void drawHl(Graphics2D g,int cx0,int cx1,int ny0,int ny1,String label,
                        String spL,String spR,boolean stacL,boolean stacR,int s,int by) {
        int lc=(stacL?1:0)+(spL!=null?1:0),rc=(stacR?1:0)+(spR!=null?1:0),row=0;
        if(stacL){g.setColor(W);g.fillOval(cx0-4,symY(by,row,s)-4,8,8);row++;}
        if(spL!=null)drawCenter(g,spL,cx0,symY(by,row,s),getFont(13,true),W);
        row=0;
        if(stacR){g.setColor(W);g.fillOval(cx1-4,symY(by,row,s)-4,8,8);row++;}
        if(spR!=null)drawCenter(g,spR,cx1,symY(by,row,s),getFont(13,true),W);
        drawCurve(g,cx0,cx1,ny0,ny1,s);
        drawCenter(g,label,(cx0+cx1)/2,symY(by,Math.max(lc,rc),s),getFont(11,true),W);
    }

    private void renderSingle(Graphics2D g, int cx, int by, Token tok) {
        int s=tok.getString(),ny=sy(by,s),sb=getSb(by);
        if(tok.isRest()){restDraw(g,cx,by+(int)(1.5*SG),tok.getDur(),tok.isDotted());return;}
        nc(g,cx,ny,tok.getFret(),s,tok.isGhost(),false);
        if(tok.getGlissPre()!=null||tok.getGlissPost()!=null) drawGliss(g,cx,ny,s,tok.getGlissPre(),tok.getGlissPost());
        if(tok.getDur()==1){}
        else if(tok.getDur()==2){
            Color scol=STRING_COLORS[clamp(s-1,0,3)]; int stemBot=getSb(by);
            g.setColor(scol);g.setStroke(new BasicStroke(2));g.drawLine(cx,stemBot-18,cx,stemBot);
            g.setStroke(new BasicStroke(1)); if(tok.isDotted())dm(g,cx+20,stemBot,3,s);
        }else if(tok.getDur()==4){stm(g,cx,ny,sb,s);if(tok.isDotted())dm(g,cx+20,sb,3,s);}
        else if(tok.getDur()==8||tok.getDur()==16){stm(g,cx,ny,sb,s);flagFancy(g,cx,sb,tok.getDur()==8?1:2,tok.isDotted(),s);}
        drawSyms(g,cx,by,s,tok.isStac(),tok.getSp());
    }

    private void renderTiedNote(Graphics2D g, int cx, int by, Token tok) {
        int s=tok.getString(),ny_=sy(by,s),sb_=getSb(by);
        nc(g,cx,ny_,tok.getFret(),s,tok.isGhost(),true);
        if(tok.getDur()==2){int hsb=getHsb(by);g.setColor(W);g.setStroke(new BasicStroke(2));g.drawLine(cx,by+3*SG+10,cx,hsb);g.setStroke(new BasicStroke(1));if(tok.isDotted())dm(g,cx+20,hsb,3,s);}
        else if(tok.getDur()==4){stm(g,cx,ny_,sb_,s);if(tok.isDotted())dm(g,cx+20,sb_,3,s);}
        else if(tok.getDur()==8||tok.getDur()==16){stm(g,cx,ny_,sb_,s);flagFancy(g,cx,sb_,tok.getDur()==8?1:2,tok.isDotted(),s);}
    }

    private void drawHeader(Graphics2D g, String title) {
        int seg=STAFF_W/4;
        for(int i=0;i<4;i++){g.setColor(STRING_COLORS[i]);g.fillRect(MARGIN_X+i*seg,16,seg,7);}
        drawCenter(g,title,PW/2,65,getFont(38,true),W);
        g.setColor(ACC);g.setStroke(new BasicStroke(2));g.drawLine(MARGIN_X,112,MARGIN_X+STAFF_W,112);
        g.setColor(CARD_BDR);g.setStroke(new BasicStroke(1));g.drawLine(MARGIN_X,116,MARGIN_X+STAFF_W,116);
        String[] labels={"G (1st)","D (2nd)","A (3rd)","E (4th)"};
        for(int i=0;i<4;i++){int x=MARGIN_X+i*220;g.setColor(STRING_COLORS[i]);g.fillOval(x,130,12,12);drawLeft(g,labels[i],x+18,136,getFont(11,false),DIM_TXT);}
        g.setStroke(new BasicStroke(1));
    }

    private void drawMeasureNum(Graphics2D g, int bx, int by, int num) {
        int tx=bx+4,ty=by-BY_OFFSET/2+14;
        g.setColor(MNUM_CLR);g.fillRect(tx-1,ty-8,21,16);
        g.setColor(CARD_BDR);g.setStroke(new BasicStroke(1));g.drawRect(tx-1,ty-8,21,16);
        drawCenter(g,String.valueOf(num),tx+9,ty,getFont(10,false),MNUM_TXT);
        g.setStroke(new BasicStroke(1));
    }

    private void drawFooter(Graphics2D g, int pageNum, int total) {
        int y=PH-35;
        g.setColor(CARD_BDR);g.setStroke(new BasicStroke(1));g.drawLine(MARGIN_X,y-10,MARGIN_X+STAFF_W,y-10);
        drawCenter(g,"— "+pageNum+" / "+total+" —",PW/2,y,getFont(12,false),DIM_TXT);
    }

    // ── PDF 변환 ─────────────────────────────────────────────

    private byte[] toPdfBytes(List<BufferedImage> pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDRectangle rect = new PDRectangle(PW, PH);
            for (BufferedImage img : pages) {
                PDPage page = new PDPage(rect);
                doc.addPage(page);
                PDImageXObject pdImg = LosslessFactory.createFromImage(doc, img);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.drawImage(pdImg, 0, 0, PW, PH);
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
