package com.neoalive.tacz_sewv.client.gui.config;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.client.Minecraft;

import com.neoalive.tacz_sewv.config.ConfigApplier;
import com.neoalive.tacz_sewv.config.ConfigEntry;
import com.neoalive.tacz_sewv.config.ConfigRegistry;
import com.neoalive.tacz_sewv.config.ConfigScope;
import com.neoalive.tacz_sewv.config.ConfigValidator;
import com.neoalive.tacz_sewv.config.ConfigValueType;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketOpenConfigUI;
import com.neoalive.tacz_sewv.network.PacketSaveConfigUI;

/**
 * The drafts behind every config screen. One session spans the home screen and every page opened
 * from it, so an edit survives moving between pages; nothing is applied until {@link #save}.
 * Values are draft strings in {@link ConfigValidator}'s format, keyed by registry index.
 */
public final class ConfigSession {

    public final boolean canEditServer;
    public final boolean global;
    private final long revision;
    private final Set<Integer> overrides;
    private final Set<Integer> savedPins;
    private final Set<Integer> resets = new HashSet<>();
    private final Set<Integer> pins = new HashSet<>();
    private final Map<Integer, String> pack;
    private final Map<Integer, String> clientDraft;
    private final Map<Integer, String> serverDraft;
    private final Map<Integer, String> clientBaseline;
    private final Map<Integer, String> serverBaseline;

    public ConfigSession(PacketOpenConfigUI packet, Map<Integer, String> clientDraft,
                         Map<Integer, String> serverDraft, Map<Integer, String> pack) {
        this.canEditServer = packet.canEditServer();
        this.global = packet.global();
        this.revision = packet.revision();
        this.overrides = Set.copyOf(packet.overrides());
        this.savedPins = Set.copyOf(packet.pinned());
        this.pack = Map.copyOf(pack);
        this.clientDraft = new HashMap<>(clientDraft);
        this.serverDraft = new HashMap<>(serverDraft);
        this.clientBaseline = Map.copyOf(clientDraft);
        this.serverBaseline = Map.copyOf(serverDraft);
    }

    private Map<Integer, String> draft(ConfigScope scope) {
        return scope == ConfigScope.CLIENT ? this.clientDraft : this.serverDraft;
    }

    private Map<Integer, String> baseline(ConfigScope scope) {
        return scope == ConfigScope.CLIENT ? this.clientBaseline : this.serverBaseline;
    }

    public boolean editable(ConfigEntry e) {
        return e.scope == ConfigScope.CLIENT || this.canEditServer;
    }

    public String get(ConfigEntry e) {
        return draft(e.scope).computeIfAbsent(e.index, k -> e.draftString());
    }

    public void set(ConfigEntry e, String value) {
        draft(e.scope).put(e.index, value);
        if (e.scope == ConfigScope.SERVER) {
            this.resets.remove(e.index);
            if (!this.overrides.contains(e.index)) this.pins.add(e.index);
        }
    }

    public void reset(ConfigEntry e) {
        if (e.scope == ConfigScope.CLIENT) {
            set(e, e.defaultDraftString());
            return;
        }
        this.pins.remove(e.index);
        if (this.overrides.contains(e.index)) this.resets.add(e.index);
        this.serverDraft.put(e.index, fallback(e));
    }

    public String fallback(ConfigEntry e) {
        return e.scope == ConfigScope.SERVER && !this.global && this.pack.containsKey(e.index)
                ? this.pack.get(e.index) : e.defaultDraftString();
    }

    public String sourceKey(ConfigEntry e) {
        if (e.scope != ConfigScope.SERVER || !this.canEditServer) return "";
        String source;
        if (!isDefault(e)) {
            source = this.global ? "global"
                    : this.savedPins.contains(e.index) || unsaved(e) ? "pinned" : "legacy";
        } else {
            source = !this.global && this.pack.containsKey(e.index) ? "global" : "builtin";
        }
        return "gui.tacz_sewv.pack.source." + source;
    }

    public boolean valid(ConfigEntry e) {
        return ConfigValidator.isValid(e, get(e));
    }

    /** Compared parsed, so "5" and "5.0" or a re-ordered case of an enum are not "changed". */
    public boolean isDefault(ConfigEntry e) {
        if (e.scope == ConfigScope.SERVER) {
            return this.resets.contains(e.index) || (!this.overrides.contains(e.index) && !this.pins.contains(e.index));
        }
        Object cur = ConfigValidator.parse(e, get(e));
        return cur != null && cur.equals(ConfigValidator.parse(e, e.defaultDraftString()));
    }

    /** Edited in this session and not saved yet. */
    public boolean unsaved(ConfigEntry e) {
        if (!editable(e) || !hasValue(e)) return false;
        if (e.scope == ConfigScope.SERVER && (this.resets.contains(e.index) || this.pins.contains(e.index))) return true;
        String d = draft(e.scope).get(e.index);
        return d != null && !d.equals(baseline(e.scope).get(e.index));
    }

    public boolean bool(String key) {
        ConfigEntry e = ConfigRegistry.byKey(key);
        return e != null && Boolean.parseBoolean(get(e));
    }

    public boolean dirty() {
        return !changes(ConfigScope.CLIENT).isEmpty()
                || (this.canEditServer && (!changes(ConfigScope.SERVER).isEmpty() || !this.resets.isEmpty()));
    }

    /** Every changed draft parses; unchanged ones are whatever the config already holds. */
    public boolean valid() {
        for (ConfigScope scope : ConfigScope.values()) {
            for (Map.Entry<Integer, String> c : changes(scope).entrySet()) {
                ConfigEntry e = ConfigRegistry.byIndex(c.getKey());
                if (e != null && !ConfigValidator.isValid(e, c.getValue())) return false;
            }
        }
        return true;
    }

    public void save(Minecraft mc) {
        if (!valid()) return;
        Map<Integer, String> client = changes(ConfigScope.CLIENT);
        if (!client.isEmpty()) ConfigApplier.applyClient(client);

        if (!this.canEditServer) return;
        Map<Integer, String> server = changes(ConfigScope.SERVER);
        if (server.isEmpty() && this.resets.isEmpty()) return;
        NetworkHandler.CHANNEL.sendToServer(new PacketSaveConfigUI(this.global, this.revision, server, this.resets));
    }

    private Map<Integer, String> changes(ConfigScope scope) {
        Map<Integer, String> draft = draft(scope);
        Map<Integer, String> baseline = baseline(scope);
        Map<Integer, String> out = new HashMap<>();
        for (Map.Entry<Integer, String> d : draft.entrySet()) {
            int key = d.getKey();
            if (scope == ConfigScope.SERVER && (this.resets.contains(key)
                    || (!this.overrides.contains(key) && !this.pins.contains(key)))) continue;
            if ((scope == ConfigScope.SERVER && this.pins.contains(key))
                    || !Objects.equals(d.getValue(), baseline.get(key))) out.put(key, d.getValue());
        }
        return out;
    }

    private static boolean hasValue(ConfigEntry e) {
        return e.type != ConfigValueType.SHORTCUT && e.type != ConfigValueType.SECTION_HEADER;
    }
}
