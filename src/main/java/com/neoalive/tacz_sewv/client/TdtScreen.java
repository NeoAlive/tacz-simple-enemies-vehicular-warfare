package com.neoalive.tacz_sewv.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.client.gui.VanillaGui;
import com.neoalive.tacz_sewv.client.skin.LogoPoolRegistry;
import com.neoalive.tacz_sewv.crew.NamePools;
import com.neoalive.tacz_sewv.crew.PmcIdentityPreference;
import com.neoalive.tacz_sewv.crew.PmcVoices;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketApplyPmcIdentity;
import com.neoalive.tacz_sewv.network.PacketFetchWebLogo;
import com.neoalive.tacz_sewv.network.PacketRequestPmcIdentity;
import com.neoalive.tacz_sewv.skin.WebLogoCache;

/**
 * Tactical Data Terminal: the player's PMC identity (company, recruit names, insignia, crew radio
 * language), in the vanilla container style. Every field is a draft until Apply, which sends one packet.
 */
public class TdtScreen extends Screen {

    private static final ResourceLocation TEXTURE = new ResourceLocation(TaczSewv.MODID, "textures/gui/tdt.png");
    private static final ResourceLocation ICONS = new ResourceLocation(TaczSewv.MODID, "textures/gui/tdt_icons.png");
    private static final int TEX_W = 512;
    private static final int TEX_H = 256;
    private static final int ICONS_SIZE = 64;

    private static final int PANEL_W = 300;
    private static final int PANEL_H = 234;
    private static final int CTRL_R = 293;
    private static final int ROW_H = 20;
    private static final int TOGGLE = 20;
    private static final int LIST_ROW = 12;
    private static final int ICON = 24;
    private static final int ICON_GAP = 4;
    private static final int GRID_ROWS = 4;
    private static final long TIP_DELAY_MS = 450;
    private static final long DISCARD_WINDOW_MS = 3000;
    /** Pop-ups draw above every other layer. */
    private static final float POP_Z = 300.0F;

    // rows, relative to the panel top
    private static final int SEC_IDENTITY = 48;
    private static final int SEC_INSIGNIA = 108;
    private static final int SEC_RADIO = 168;
    private static final int ROW_COMPANY = 62;
    private static final int ROW_NAMES = 84;
    private static final int ROW_PICK = 122;
    private static final int ROW_DETAIL = 144;
    private static final int ROW_VOICE = 182;
    private static final int ROW_FOOTER = 207;

    // tdt_icons.png
    private static final int SEC_ICON = 12;
    private static final int SEC_ID_U = 0, SEC_INSIGNIA_U = 12, SEC_RADIO_U = 24;
    private static final int LIBRARY_U = 0, WEB_U = 16, HOURGLASS_U = 32, GLYPH_V = 16;
    private static final int CARET_U = 48, CARET_V = 16, CARET_OFF_V = 21, CARET_W = 7, CARET_H = 4;
    private static final int FRAME_U = 0, FRAME_V = 32;
    private static final int TICK_U = 48, TICK_V = 32, TICK_W = 7, TICK_H = 6;

    private static final int COL_SUBTLE = 0x606060;
    private static final int COL_DIRTY = 0x8A5A00;
    private static final int COL_DISCARD = 0xB02020;
    private static final int COL_PLATE = 0xFFDCD7C5;
    private static final int COL_HOVER = 0x60FFFFFF;

    private enum Pop { NONE, NAMES, POOL, LOGO, VOICE }

    private record Rect(int x, int y, int w, int h) {
        int r() {
            return this.x + this.w;
        }

        int b() {
            return this.y + this.h;
        }

        boolean has(double mx, double my) {
            return mx >= this.x && mx < r() && my >= this.y && my < b();
        }
    }

    private record Opt(String key, String label) {
    }

    // Saved state, mirrored from the server.
    private static String savedCompany = "";
    private static String savedNames = NamePools.RANDOM;
    private static String savedVoice = PmcVoices.DEFAULT;
    private static String savedPool = PmcIdentityPreference.DEFAULT_POOL;
    private static String savedLogo = PmcIdentityPreference.DEFAULT_LOGO;
    private static String savedUrl = "";

    // Drafts, committed by Apply.
    private static String draftCompany = "";
    private static String draftNames = NamePools.RANDOM;
    /** Name categories as the server has them, synced with the identity. */
    private static List<String> serverNameCategories = List.of();
    private static String draftVoice = PmcVoices.DEFAULT;
    private static String draftPool = PmcIdentityPreference.DEFAULT_POOL;
    private static String draftLogo = PmcIdentityPreference.DEFAULT_LOGO;
    private static String draftUrl = "";

    private static boolean webView;
    private static String libPool = PmcIdentityPreference.DEFAULT_POOL;
    private static String libLogo = PmcIdentityPreference.DEFAULT_LOGO;
    private static String urlText = "";
    @Nullable
    private static String pendingUrl;
    private static String webError = "";
    /** Set by any edit; a server snapshot then updates the saved values only, never the drafts. */
    private static boolean edited;

    /** Last server-synced logo pool, used by helmet DogTag compositing. */
    public static String savedLogoPool() {
        return savedPool;
    }

    /** Last server-synced logo id, used by helmet DogTag compositing. */
    public static String savedLogoId() {
        return savedLogo;
    }

    public static void receiveIdentitySync(String company, String pool, String logo, String url, String names,
            String voice, List<String> nameCategories) {
        serverNameCategories = List.copyOf(nameCategories);
        savedCompany = company;
        savedPool = pool;
        savedLogo = logo;
        savedUrl = url;
        savedNames = names;
        savedVoice = PmcVoices.sanitize(voice);
        if (!edited) revert();
    }

    /** Answer to a Load. Ignored unless it is for the link this terminal asked about last. */
    public static void receiveWebLogo(String url, String id, String error) {
        if (pendingUrl == null || !pendingUrl.equals(url)) return;
        pendingUrl = null;
        if (id.isEmpty()) {
            webError = error;
            return;
        }
        webError = "";
        draftPool = WebLogoCache.POOL;
        draftLogo = id;
        draftUrl = url;
        edited = true;
    }

    public void onIdentitySynced() {
        if (this.companyBox != null) this.companyBox.setValue(draftCompany);
        if (this.urlBox != null) this.urlBox.setValue(urlText);
    }

    private static void revert() {
        draftCompany = savedCompany;
        draftNames = savedNames;
        draftVoice = savedVoice;
        draftPool = savedPool;
        draftLogo = savedLogo;
        draftUrl = savedUrl;
        webView = WebLogoCache.POOL.equals(savedPool);
        if (!webView) {
            libPool = savedPool;
            libLogo = savedLogo;
        }
        urlText = savedUrl;
        pendingUrl = null;
        webError = "";
        edited = false;
    }

    private static boolean dirty() {
        return !draftCompany.equals(savedCompany) || !draftNames.equals(savedNames)
                || !draftVoice.equals(savedVoice) || !draftPool.equals(savedPool)
                || !draftLogo.equals(savedLogo) || !draftUrl.equals(savedUrl);
    }

    private int left;
    private int top;
    private int labelW;
    private int ctrlX;
    private Rect names;
    private Rect pick;
    private Rect detail;
    private Rect voice;
    private Rect status;
    @Nullable
    private EditBox companyBox;
    @Nullable
    private EditBox urlBox;
    private RowButton namesButton;
    private RowButton poolButton;
    private RowButton logoButton;
    private RowButton voiceButton;
    private IconToggle libraryToggle;
    private IconToggle webToggle;
    private Button loadButton;
    private Button applyButton;
    private Button revertButton;

    private Pop pop = Pop.NONE;
    private int gridScroll;
    private long discardArmedAt = -1;
    @Nullable
    private String tipKey;
    private long tipSince;

    private TdtScreen() {
        super(Component.translatable("gui.tacz_sewv.tdt.title"));
    }

    public static void open() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        mc.setScreen(new TdtScreen());
    }

    // --- Layout --------------------------------------------------------------

    @Override
    protected void init() {
        this.left = (this.width - PANEL_W) / 2;
        this.top = Math.max(2, (this.height - PANEL_H) / 2);

        int lw = 0;
        for (String k : new String[]{"pmc_company", "full_names", "logo_pool", "logo_icon", "web_url", "web_status",
                "voice"}) {
            lw = Math.max(lw, this.font.width(I18n.get("gui.tacz_sewv.tdt." + k)));
        }
        this.labelW = lw;
        this.ctrlX = this.left + 8 + lw + 6;
        int cw = this.left + CTRL_R - this.ctrlX;
        int pickW = cw - 2 * (TOGGLE + 2);

        this.names = new Rect(this.ctrlX, this.top + ROW_NAMES, cw, ROW_H);
        this.pick = new Rect(this.ctrlX, this.top + ROW_PICK, pickW, ROW_H);
        this.detail = new Rect(this.ctrlX, this.top + ROW_DETAIL, cw, ROW_H);
        this.voice = new Rect(this.ctrlX, this.top + ROW_VOICE, cw, ROW_H);

        this.companyBox = box(new Rect(this.ctrlX, this.top + ROW_COMPANY, cw, ROW_H), 30,
                "gui.tacz_sewv.tdt.pmc_company.hint");
        this.companyBox.setValue(draftCompany);
        this.companyBox.setResponder(v -> {
            if (v.strip().equals(draftCompany)) return;
            draftCompany = v.strip();
            edited = true;
        });
        this.namesButton = addRenderableWidget(new RowButton(this.names, () -> nameLabel(draftNames), false,
                () -> openPop(Pop.NAMES)));

        this.poolButton = addRenderableWidget(new RowButton(this.pick,
                () -> pretty(libPool.startsWith("pmc_") ? libPool.substring(4) : libPool), false,
                () -> openPop(Pop.POOL)));
        this.urlBox = box(this.pick, WebLogoCache.MAX_URL, "gui.tacz_sewv.tdt.web_url.hint");
        this.urlBox.setValue(urlText);
        this.urlBox.setResponder(v -> {
            if (v.equals(urlText)) return;
            urlText = v;
            webError = "";
            edited = true;
        });
        int tx = this.pick.r() + 2;
        this.libraryToggle = addRenderableWidget(new IconToggle(tx, this.pick.y(), LIBRARY_U, false));
        this.webToggle = addRenderableWidget(new IconToggle(tx + TOGGLE + 2, this.pick.y(), WEB_U, true));

        this.logoButton = addRenderableWidget(new RowButton(this.detail, () -> libLogo, true, () -> {
            if (LogoPoolRegistry.iconsIn(libPool).isEmpty()) return;
            this.gridScroll = scrollTo(LogoPoolRegistry.iconsIn(libPool), libLogo);
            openPop(Pop.LOGO);
        }));
        int loadW = Math.max(40, this.font.width(I18n.get("gui.tacz_sewv.tdt.web_load")) + 12);
        this.loadButton = addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.tdt.web_load"),
                b -> loadUrl()).bounds(this.detail.r() - loadW, this.detail.y(), loadW, ROW_H).build());
        this.status = new Rect(this.detail.x(), this.detail.y(), this.detail.w() - loadW - 2, ROW_H);

        this.voiceButton = addRenderableWidget(new RowButton(this.voice, () -> voiceName(draftVoice), false,
                () -> openPop(Pop.VOICE)));

        int fy = this.top + ROW_FOOTER;
        addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.tdt.identity_reset"),
                b -> defaults()).bounds(this.left + 7, fy, 94, ROW_H).build());
        this.revertButton = addRenderableWidget(Button.builder(
                Component.translatable("gui.tacz_sewv.tdt.identity_revert"), b -> {
                    revert();
                    onIdentitySynced();
                }).bounds(this.left + 103, fy, 94, ROW_H).build());
        this.applyButton = addRenderableWidget(Button.builder(
                Component.translatable("gui.tacz_sewv.tdt.identity_apply"), b -> apply())
                .bounds(this.left + 199, fy, 94, ROW_H).build());

        this.pop = Pop.NONE;
        syncWidgets();
        NetworkHandler.CHANNEL.sendToServer(new PacketRequestPmcIdentity());
    }

    /** A vanilla bordered box filling the row; the border sits just outside the widget bounds. */
    private EditBox box(Rect field, int maxLen, String hintKey) {
        EditBox b = new EditBox(this.font, field.x() + 1, field.y() + 1, field.w() - 2, field.h() - 2,
                Component.empty());
        b.setMaxLength(maxLen);
        b.setHint(Component.translatable(hintKey).withStyle(s -> s.withColor(0x707070)));
        addRenderableWidget(b);
        return b;
    }

    /** Visibility and enabled state follow the drafts, which change from many places. */
    private void syncWidgets() {
        this.poolButton.visible = !webView;
        this.logoButton.visible = !webView;
        if (this.urlBox != null) this.urlBox.visible = webView;
        this.loadButton.visible = webView;
        this.loadButton.active = pendingUrl == null && !urlText.isBlank();
        boolean dirty = dirty();
        this.applyButton.active = dirty;
        this.revertButton.active = dirty;
    }

    // --- Options -------------------------------------------------------------

    private static List<Opt> nameOptions() {
        List<Opt> out = new ArrayList<>();
        out.add(new Opt(NamePools.RANDOM, I18n.get("gui.tacz_sewv.tdt.names.random")));
        List<String> keys = serverNameCategories.isEmpty() ? NamePools.active().categoryKeys() : serverNameCategories;
        for (String k : keys) out.add(new Opt(k, pretty(k)));
        return out;
    }

    private static List<Opt> poolOptions() {
        List<Opt> out = new ArrayList<>();
        for (String id : LogoPoolRegistry.poolIds()) {
            if (id.startsWith("pmc_")) out.add(new Opt(id, pretty(id.substring(4))));
        }
        if (out.isEmpty()) out.add(new Opt(PmcIdentityPreference.DEFAULT_POOL, pretty("default")));
        return out;
    }

    private static List<Opt> voiceOptions() {
        List<Opt> out = new ArrayList<>();
        for (PmcVoices.Voice v : PmcVoices.ALL) out.add(new Opt(v.key(), voiceName(v.key())));
        return out;
    }

    private static String voiceName(String key) {
        PmcVoices.Voice v = PmcVoices.of(key);
        return v == null || v.name() == null ? I18n.get("gui.tacz_sewv.tdt.voice.default") : v.name();
    }

    private static String nameLabel(String key) {
        return NamePools.RANDOM.equalsIgnoreCase(key) ? I18n.get("gui.tacz_sewv.tdt.names.random") : pretty(key);
    }

    /** {@code SOUTH_AFRICAN} or {@code south_african} to {@code South african}. */
    private static String pretty(String key) {
        String s = key.replace('_', ' ').toLowerCase(Locale.ROOT);
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private List<Opt> popOptions() {
        return switch (this.pop) {
            case NAMES -> nameOptions();
            case POOL -> poolOptions();
            case VOICE -> voiceOptions();
            default -> List.of();
        };
    }

    @Nullable
    private Rect popAnchor() {
        return switch (this.pop) {
            case NAMES -> this.names;
            case POOL -> this.pick;
            case LOGO -> this.detail;
            case VOICE -> this.voice;
            default -> null;
        };
    }

    private String popSelected() {
        return switch (this.pop) {
            case NAMES -> draftNames;
            case POOL -> libPool;
            case VOICE -> draftVoice;
            default -> "";
        };
    }

    private void choose(String key) {
        edited = true;
        switch (this.pop) {
            case NAMES -> draftNames = key;
            case VOICE -> draftVoice = key;
            case POOL -> {
                libPool = key;
                List<String> icons = LogoPoolRegistry.iconsIn(key);
                if (!icons.contains(libLogo) && !icons.isEmpty()) libLogo = icons.get(0);
                draftPool = libPool;
                draftLogo = libLogo;
                draftUrl = "";
            }
            default -> {
            }
        }
    }

    // --- Pop-up geometry -----------------------------------------------------

    /** Places a pop-up of size w by h under its anchor, or above it when there is no room below. */
    private Rect placePop(Rect anchor, int w, int h) {
        int x = Mth.clamp(anchor.x(), 4, Math.max(4, this.width - w - 4));
        int y = anchor.b() + 1;
        if (y + h > this.height - 4) y = anchor.y() - h - 1;
        return new Rect(x, Math.max(4, y), w, h);
    }

    private int listCols(int n) {
        return n <= 10 ? 1 : n <= 24 ? 2 : 3;
    }

    private Rect listBox(List<Opt> opts, Rect anchor) {
        int cols = listCols(opts.size());
        int rows = (opts.size() + cols - 1) / cols;
        int colW = 0;
        for (Opt o : opts) colW = Math.max(colW, this.font.width(o.label()));
        colW = Math.max(colW + 18, anchor.w() / cols);
        return placePop(anchor, cols * colW + 6, rows * LIST_ROW + 6);
    }

    private int listAt(List<Opt> opts, Rect box, double mx, double my) {
        if (!box.has(mx, my)) return -1;
        int cols = listCols(opts.size());
        int rows = (opts.size() + cols - 1) / cols;
        int colW = (box.w() - 6) / cols;
        int col = (int) (mx - box.x() - 3) / colW;
        int row = (int) (my - box.y() - 3) / LIST_ROW;
        if (col < 0 || col >= cols || row < 0 || row >= rows) return -1;
        int idx = col * rows + row;
        return idx < opts.size() ? idx : -1;
    }

    private int gridCols(int n) {
        return Mth.clamp(n, 1, 8);
    }

    private Rect gridBox(int n, Rect anchor) {
        int cols = gridCols(n);
        int rows = Math.min(GRID_ROWS, (n + cols - 1) / cols);
        int w = Math.max(anchor.w(), cols * (ICON + ICON_GAP) + ICON_GAP + 4);
        int h = 16 + rows * (ICON + ICON_GAP) + ICON_GAP + 12;
        return placePop(anchor, w, h);
    }

    private int gridAt(List<String> icons, Rect box, double mx, double my) {
        int cols = gridCols(icons.size());
        int x0 = box.x() + (box.w() - (cols * (ICON + ICON_GAP) - ICON_GAP)) / 2;
        int y0 = box.y() + 16;
        int visible = Math.min(GRID_ROWS, (icons.size() + cols - 1) / cols);
        for (int r = 0; r < visible; r++) {
            for (int c = 0; c < cols; c++) {
                int idx = (r + this.gridScroll) * cols + c;
                if (idx >= icons.size()) return -1;
                int ix = x0 + c * (ICON + ICON_GAP);
                int iy = y0 + r * (ICON + ICON_GAP);
                if (mx >= ix && mx < ix + ICON && my >= iy && my < iy + ICON) return idx;
            }
        }
        return -1;
    }

    // --- Actions -------------------------------------------------------------

    private void setSource(boolean web) {
        if (web == webView) return;
        webView = web;
        edited = true;
        if (!web && WebLogoCache.POOL.equals(draftPool)) {
            draftPool = libPool;
            draftLogo = libLogo;
            draftUrl = "";
        } else if (web) {
            String url = urlText.strip();
            String id = WebLogoCache.idFor(url);
            if (!url.isEmpty() && LogoPoolRegistry.texture(WebLogoCache.POOL, id) != null) {
                draftPool = WebLogoCache.POOL;
                draftLogo = id;
                draftUrl = url;
            }
        }
        syncWidgets();
    }

    private void loadUrl() {
        String url = urlText.strip();
        if (url.isEmpty() || pendingUrl != null) return;
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            webError = WebLogoCache.ERR_BAD_URL;
            return;
        }
        String id = WebLogoCache.idFor(url);
        webError = "";
        edited = true;
        if (LogoPoolRegistry.texture(WebLogoCache.POOL, id) != null) {
            draftPool = WebLogoCache.POOL;
            draftLogo = id;
            draftUrl = url;
            return;
        }
        pendingUrl = url;
        NetworkHandler.CHANNEL.sendToServer(new PacketFetchWebLogo(url));
    }

    private void apply() {
        if (!dirty()) return;
        edited = false;
        NetworkHandler.CHANNEL.sendToServer(new PacketApplyPmcIdentity(
                draftCompany, draftNames, draftVoice, draftPool, draftLogo, draftUrl));
    }

    private void defaults() {
        draftCompany = "";
        draftNames = NamePools.RANDOM;
        draftVoice = PmcVoices.DEFAULT;
        libPool = PmcIdentityPreference.DEFAULT_POOL;
        libLogo = PmcIdentityPreference.DEFAULT_LOGO;
        draftPool = libPool;
        draftLogo = libLogo;
        draftUrl = "";
        webView = false;
        webError = "";
        edited = true;
        onIdentitySynced();
        syncWidgets();
    }

    // --- Input ---------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        this.discardArmedAt = -1;
        if (this.pop != Pop.NONE) {
            if (button == 0 && clickPop(mx, my)) click();
            this.pop = Pop.NONE;
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void openPop(Pop p) {
        this.pop = p;
        setFocused(null);
    }

    private int scrollTo(List<String> icons, String icon) {
        int cols = gridCols(icons.size());
        int rows = (icons.size() + cols - 1) / cols;
        int row = Math.max(0, icons.indexOf(icon)) / cols;
        return Mth.clamp(row - GRID_ROWS + 1, 0, Math.max(0, rows - GRID_ROWS));
    }

    private boolean clickPop(double mx, double my) {
        Rect anchor = popAnchor();
        if (anchor == null) return false;
        if (this.pop == Pop.LOGO) {
            List<String> icons = LogoPoolRegistry.iconsIn(libPool);
            int idx = gridAt(icons, gridBox(icons.size(), anchor), mx, my);
            if (idx < 0) return false;
            libLogo = icons.get(idx);
            edited = true;
            draftPool = libPool;
            draftLogo = libLogo;
            draftUrl = "";
            return true;
        }
        List<Opt> opts = popOptions();
        int idx = listAt(opts, listBox(opts, anchor), mx, my);
        if (idx < 0) return false;
        choose(opts.get(idx).key());
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (this.pop == Pop.LOGO) {
            List<String> icons = LogoPoolRegistry.iconsIn(libPool);
            int cols = gridCols(icons.size());
            int rows = (icons.size() + cols - 1) / cols;
            this.gridScroll = Mth.clamp(this.gridScroll - (int) Math.signum(delta), 0,
                    Math.max(0, rows - GRID_ROWS));
            return true;
        }
        return super.mouseScrolled(mx, my, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (this.pop != Pop.NONE) {
                this.pop = Pop.NONE;
                return true;
            }
            long now = Util.getMillis();
            if (dirty() && (this.discardArmedAt < 0 || now - this.discardArmedAt > DISCARD_WINDOW_MS)) {
                this.discardArmedAt = now;
                return true;
            }
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (this.urlBox != null && this.urlBox.isFocused()) loadUrl();
            else apply();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        revert();
        super.onClose();
    }

    private static void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    // --- Render --------------------------------------------------------------

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        syncWidgets();
        renderBackground(g);
        boolean live = this.pop == Pop.NONE;
        int mx = live ? mouseX : -1;
        int my = live ? mouseY : -1;

        g.blit(TEXTURE, this.left, this.top, 0, 0, PANEL_W, PANEL_H, TEX_W, TEX_H);
        renderHeader(g);
        section(g, SEC_IDENTITY, SEC_ID_U, "section.identity");
        section(g, SEC_INSIGNIA, SEC_INSIGNIA_U, "section.insignia");
        section(g, SEC_RADIO, SEC_RADIO_U, "section.radio");
        label(g, ROW_COMPANY, "pmc_company");
        label(g, ROW_NAMES, "full_names");
        label(g, ROW_PICK, webView ? "web_url" : "logo_pool");
        label(g, ROW_DETAIL, webView ? "web_status" : "logo_icon");
        label(g, ROW_VOICE, "voice");
        if (webView) renderStatus(g, mx, my);

        super.render(g, mx, my, partialTick);

        if (!live) {
            g.pose().pushPose();
            g.pose().translate(0.0F, 0.0F, POP_Z);
            if (this.pop == Pop.LOGO) renderGrid(g, mouseX, mouseY);
            else renderList(g, mouseX, mouseY);
            g.pose().popPose();
        } else {
            renderTip(g, mouseX, mouseY);
        }
    }

    private void renderHeader(GuiGraphics g) {
        g.fill(this.left + 8, this.top + 8, this.left + 38, this.top + 38, COL_PLATE);
        logo(g, draftPool, draftLogo, this.left + 9, this.top + 9, 28);

        int tx = this.left + 46;
        int tr = this.left + CTRL_R;
        g.drawString(this.font, this.title, tx, this.top + 12, VanillaGui.LABEL, false);
        if (dirty()) {
            int room = tr - (tx + this.font.width(this.title) + 8);
            String state = fit(I18n.get("gui.tacz_sewv.tdt.state.dirty"), room);
            g.drawString(this.font, state, tr - this.font.width(state), this.top + 12, COL_DIRTY, false);
        }
        boolean discard = this.discardArmedAt >= 0 && Util.getMillis() - this.discardArmedAt <= DISCARD_WINDOW_MS;
        String sub;
        int color;
        if (discard) {
            sub = I18n.get("gui.tacz_sewv.tdt.state.discard");
            color = COL_DISCARD;
        } else if (draftCompany.isEmpty()) {
            sub = I18n.get("gui.tacz_sewv.tdt.subtitle.none");
            color = COL_SUBTLE;
        } else {
            sub = draftCompany;
            color = VanillaGui.LABEL;
        }
        g.drawString(this.font, fit(sub, tr - tx), tx, this.top + 25, color, false);
    }

    private void section(GuiGraphics g, int y, int iconU, String key) {
        int x = this.left + 8;
        int ty = this.top + y;
        g.blit(ICONS, x, ty + 1, iconU, 0, SEC_ICON, SEC_ICON, ICONS_SIZE, ICONS_SIZE);
        String text = I18n.get("gui.tacz_sewv.tdt." + key);
        g.drawString(this.font, text, x + 16, ty + 3, VanillaGui.LABEL, false);
        VanillaGui.rule(g, x + 16 + this.font.width(text) + 4, this.left + CTRL_R - 1, ty + 6);
    }

    private void label(GuiGraphics g, int row, String key) {
        g.drawString(this.font, fit(I18n.get("gui.tacz_sewv.tdt." + key), this.labelW), this.left + 8,
                this.top + row + 6, VanillaGui.LABEL, false);
    }

    private void renderStatus(GuiGraphics g, int mx, int my) {
        String text;
        int color;
        int iconU;
        ResourceLocation sheet = VanillaGui.ICONS;
        int sheetW = VanillaGui.ICONS_W;
        int sheetH = VanillaGui.ICONS_H;
        boolean usingWeb = WebLogoCache.POOL.equals(draftPool);
        if (pendingUrl != null) {
            text = I18n.get("gui.tacz_sewv.tdt.web.loading");
            color = VanillaGui.WARN;
            iconU = HOURGLASS_U;
            sheet = ICONS;
            sheetW = ICONS_SIZE;
            sheetH = ICONS_SIZE;
        } else if (!webError.isEmpty()) {
            text = I18n.get("gui.tacz_sewv.tdt.web.error." + webError);
            color = VanillaGui.BAD;
            iconU = VanillaGui.ICON_BAD_U;
        } else if (usingWeb && urlText.strip().equals(draftUrl)) {
            boolean have = LogoPoolRegistry.texture(draftPool, draftLogo) != null;
            boolean applied = draftLogo.equals(savedLogo) && draftPool.equals(savedPool);
            text = I18n.get(!have ? "gui.tacz_sewv.tdt.web.missing"
                    : applied ? "gui.tacz_sewv.tdt.web.in_use" : "gui.tacz_sewv.tdt.web.ready");
            color = have ? VanillaGui.OK : VanillaGui.BAD;
            iconU = have ? VanillaGui.ICON_OK_U : VanillaGui.ICON_BAD_U;
        } else {
            text = I18n.get("gui.tacz_sewv.tdt.web.idle");
            color = VanillaGui.NEUTRAL;
            iconU = VanillaGui.ICON_UNKNOWN_U;
        }
        Rect r = this.status;
        VanillaGui.well(g, r.x(), r.y(), r.w(), r.h());
        int iconV = sheet == ICONS ? GLYPH_V : 0;
        g.blit(sheet, r.x() + 2, r.y() + 2, iconU, iconV, 16, 16, sheetW, sheetH);
        int textW = r.w() - 22;
        g.drawString(this.font, fit(text, textW), r.x() + 20, r.y() + 6, color, true);
        if (r.has(mx, my) && this.font.width(text) > textW) {
            g.renderTooltip(this.font, this.font.split(Component.literal(text), 220), mx, my);
        }
    }

    private void renderList(GuiGraphics g, int mx, int my) {
        Rect anchor = popAnchor();
        if (anchor == null) return;
        List<Opt> opts = popOptions();
        Rect box = listBox(opts, anchor);
        popFrame(g, box);
        int cols = listCols(opts.size());
        int rows = (opts.size() + cols - 1) / cols;
        int colW = (box.w() - 6) / cols;
        int hovered = listAt(opts, box, mx, my);
        String selected = popSelected();
        for (int i = 0; i < opts.size(); i++) {
            int ex = box.x() + 3 + (i / rows) * colW;
            int ey = box.y() + 3 + (i % rows) * LIST_ROW;
            boolean sel = opts.get(i).key().equalsIgnoreCase(selected);
            if (i == hovered) g.fill(ex, ey, ex + colW, ey + LIST_ROW, COL_HOVER);
            if (sel) g.blit(ICONS, ex + 2, ey + 3, TICK_U, TICK_V, TICK_W, TICK_H, ICONS_SIZE, ICONS_SIZE);
            g.drawString(this.font, fit(opts.get(i).label(), colW - 14), ex + 12, ey + 2, VanillaGui.LABEL, false);
        }
    }

    private void renderGrid(GuiGraphics g, int mx, int my) {
        List<String> icons = LogoPoolRegistry.iconsIn(libPool);
        Rect box = gridBox(icons.size(), this.detail);
        popFrame(g, box);
        g.drawString(this.font, fit(pretty(libPool.startsWith("pmc_") ? libPool.substring(4) : libPool),
                box.w() - 12), box.x() + 6, box.y() + 5, VanillaGui.LABEL, false);
        int cols = gridCols(icons.size());
        int totalRows = (icons.size() + cols - 1) / cols;
        if (totalRows > GRID_ROWS) {
            String page = (this.gridScroll + 1) + "-" + Math.min(totalRows, this.gridScroll + GRID_ROWS) + "/" + totalRows;
            g.drawString(this.font, page, box.r() - 6 - this.font.width(page), box.y() + 5, COL_SUBTLE, false);
        }
        int x0 = box.x() + (box.w() - (cols * (ICON + ICON_GAP) - ICON_GAP)) / 2;
        int y0 = box.y() + 16;
        int hovered = gridAt(icons, box, mx, my);
        int visible = Math.min(GRID_ROWS, totalRows);
        for (int r = 0; r < visible; r++) {
            for (int c = 0; c < cols; c++) {
                int idx = (r + this.gridScroll) * cols + c;
                if (idx >= icons.size()) break;
                int ix = x0 + c * (ICON + ICON_GAP);
                int iy = y0 + r * (ICON + ICON_GAP);
                boolean sel = icons.get(idx).equals(libLogo);
                VanillaGui.well(g, ix - 1, iy - 1, ICON + 2, ICON + 2);
                logo(g, libPool, icons.get(idx), ix, iy, ICON);
                if (sel) outline(g, ix - 2, iy - 2, ICON + 4, 0xFFFFFFFF);
                else if (idx == hovered) g.fill(ix, iy, ix + ICON, iy + ICON, 0x40FFFFFF);
            }
        }
        String name = hovered >= 0 ? icons.get(hovered) : libLogo;
        g.drawString(this.font, fit(name, box.w() - 12), box.x() + 6, box.b() - 11, COL_SUBTLE, false);
    }

    private void renderTip(GuiGraphics g, int mx, int my) {
        String key = null;
        if (rowHit(ROW_COMPANY, mx, my)) key = "pmc_company.tip";
        else if (rowHit(ROW_NAMES, mx, my)) key = "full_names.tip";
        else if (rowHit(ROW_PICK, mx, my) || rowHit(ROW_DETAIL, mx, my)) key = webView ? "web_url.tip" : "logo_icon.tip";
        else if (rowHit(ROW_VOICE, mx, my)) key = "voice.tip";
        if (key == null || !key.equals(this.tipKey)) {
            this.tipKey = key;
            this.tipSince = Util.getMillis();
            return;
        }
        if (Util.getMillis() - this.tipSince < TIP_DELAY_MS) return;
        g.renderTooltip(this.font, this.font.split(Component.translatable("gui.tacz_sewv.tdt." + key), 220),
                mx, my);
    }

    /** The label part of a row, so the tooltip never covers the control being used. */
    private boolean rowHit(int row, int mx, int my) {
        int y = this.top + row;
        return mx >= this.left + 8 && mx < this.ctrlX && my >= y && my < y + ROW_H;
    }

    // --- Drawing helpers -----------------------------------------------------

    private void popFrame(GuiGraphics g, Rect r) {
        VanillaGui.nineSlice(g, ICONS, ICONS_SIZE, ICONS_SIZE, FRAME_U, FRAME_V, r.x(), r.y(), r.w(), r.h());
    }

    private static void outline(GuiGraphics g, int x, int y, int size, int c) {
        g.fill(x, y, x + size, y + 1, c);
        g.fill(x, y + size - 1, x + size, y + size, c);
        g.fill(x, y, x + 1, y + size, c);
        g.fill(x + size - 1, y, x + size, y + size, c);
    }

    /** A logo on a light plate, so dark ink on transparency stays readable. */
    private static void logo(GuiGraphics g, String pool, String icon, int x, int y, int size) {
        g.fill(x, y, x + size, y + size, COL_PLATE);
        ResourceLocation tex = LogoPoolRegistry.texture(pool, icon);
        if (tex == null) tex = LogoPoolRegistry.defaultTexture();
        if (tex == null) return;
        g.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        g.blit(tex, x, y, 0, 0, size, size, size, size);
    }

    private String fit(String s, int w) {
        return VanillaGui.clip(this.font, s, Math.max(0, w));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // --- Widgets -------------------------------------------------------------

    /** A vanilla button that reads like a dropdown: value on the left, caret on the right. */
    private final class RowButton extends Button {
        private final Supplier<String> text;
        private final boolean withLogo;

        RowButton(Rect r, Supplier<String> text, boolean withLogo, Runnable press) {
            super(r.x(), r.y(), r.w(), r.h(), Component.empty(), b -> press.run(), DEFAULT_NARRATION);
            this.text = text;
            this.withLogo = withLogo;
        }

        @Override
        public Component getMessage() {
            return Component.literal(this.text.get());
        }

        @Override
        public void renderString(GuiGraphics g, Font font, int color) {
            int x = getX() + 6;
            if (this.withLogo) {
                logo(g, libPool, libLogo, getX() + 3, getY() + 3, 14);
                x = getX() + 21;
            }
            int right = getX() + this.width - 14;
            g.drawString(font, VanillaGui.clip(font, this.text.get(), right - x - 2), x, getY() + (this.height - 8) / 2,
                    color, true);
            g.blit(ICONS, getX() + this.width - 11, getY() + 8, CARET_U, this.active ? CARET_V : CARET_OFF_V,
                    CARET_W, CARET_H, ICONS_SIZE, ICONS_SIZE);
        }
    }

    /** Library or web insignia source. The chosen one is framed white, the other dimmed. */
    private final class IconToggle extends Button {
        private final int u;
        private final boolean web;

        IconToggle(int x, int y, int u, boolean web) {
            super(x, y, TOGGLE, TOGGLE,
                    Component.translatable("gui.tacz_sewv.tdt.logo_source")
                            .append(": ")
                            .append(Component.translatable(web ? "gui.tacz_sewv.tdt.logo_source.web"
                                    : "gui.tacz_sewv.tdt.logo_source.library")),
                    b -> setSource(web), DEFAULT_NARRATION);
            this.u = u;
            this.web = web;
            setTooltip(Tooltip.create(getMessage()));
        }

        @Override
        public void renderString(GuiGraphics g, Font font, int color) {
            boolean on = webView == this.web;
            if (!on) g.setColor(0.55F, 0.55F, 0.55F, 1.0F);
            g.blit(ICONS, getX() + 2, getY() + 2, this.u, GLYPH_V, 16, 16, ICONS_SIZE, ICONS_SIZE);
            g.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            if (on) outline(g, getX(), getY(), TOGGLE, 0xFFFFFFFF);
        }
    }
}
