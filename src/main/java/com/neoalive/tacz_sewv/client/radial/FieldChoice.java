package com.neoalive.tacz_sewv.client.radial;

import java.util.List;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.command.quick.QuickCommandRegistry;
import com.neoalive.tacz_sewv.command.quick.QuickMinefieldPipeline;
import com.neoalive.tacz_sewv.command.quick.QuickPlaneRolePipeline;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachMethod;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Side;
import com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderLevel;
import com.neoalive.tacz_sewv.entity.ai.support.mines.MinefieldPlanner;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;
import com.neoalive.tacz_sewv.item.PlaneAttackMode;
import com.neoalive.tacz_sewv.item.PlaneRole;

/**
 * The values the two engineer-ish leaves carry. Deploy Equipment: Ctrl+scroll flips whether the unit
 * also crews what it sets down (off by default). Deploy Minefield: Ctrl+scroll steps the mine type
 * (Auto first, then the server's MINE pool), Alt+scroll the shape. Both ride the pipeline id.
 */
public final class FieldChoice {

    private static boolean manNow = false;
    private static List<String> minePool = List.of();
    /** 0 = Auto, otherwise {@code minePool[mineIndex - 1]}. */
    private static int mineIndex = 0;
    private static MinefieldPlanner.ShapeChoice shape = MinefieldPlanner.ShapeChoice.AUTO;
    private static PlaneRole planeRole = PlaneRole.AUTO;
    private static PlaneAttackMode airMode = PlaneAttackMode.AUTO;

    private static Side stackSide = Side.AUTO;
    private static BreachMethod breachMethod = BreachMethod.KICK;

    private static CommanderLevel commanderLevel = CommanderLevel.ROUTINE;

    private FieldChoice() {}

    public static void setMinePool(List<String> ids) {
        minePool = List.copyOf(ids);
        if (mineIndex > minePool.size()) mineIndex = 0;
    }

    public static boolean isChoiceLeaf(String pipelineId) {
        return QuickCommandRegistry.ID_QUICK_DEPLOY_EQUIPMENT.equals(pipelineId)
                || QuickCommandRegistry.ID_QUICK_MINEFIELD.equals(pipelineId)
                || QuickCommandRegistry.ID_PLANE_ROLE.equals(pipelineId)
                || QuickCommandRegistry.isDoorOrder(pipelineId)
                || isCommanderLeaf(pipelineId)
                || isAirLeaf(pipelineId);
    }

    public static boolean isAirLeaf(String pipelineId) {
        return QuickCommandRegistry.ID_SUPPORT_AIR.equals(pipelineId);
    }

    public static boolean isCommanderLeaf(String pipelineId) {
        return QuickCommandRegistry.ID_PLATOON_AUTO_ORDERS.equals(pipelineId);
    }

    public static boolean isPlaneRoleLeaf(String pipelineId) {
        return QuickCommandRegistry.ID_PLANE_ROLE.equals(pipelineId);
    }

    public static boolean isMinefieldLeaf(String pipelineId) {
        return QuickCommandRegistry.ID_QUICK_MINEFIELD.equals(pipelineId);
    }

    /** Ctrl+scroll. Returns whether anything moved. */
    public static boolean step(String pipelineId, int dir) {
        if (QuickCommandRegistry.ID_QUICK_DEPLOY_EQUIPMENT.equals(pipelineId)) {
            manNow = !manNow;
            return true;
        }
        if (isPlaneRoleLeaf(pipelineId)) {
            planeRole = dir > 0 ? planeRole.next() : planeRole.previous();
            return true;
        }
        if (isCommanderLeaf(pipelineId)) {
            CommanderLevel[] all = CommanderLevel.values();
            commanderLevel = all[Math.floorMod(commanderLevel.ordinal() + Integer.signum(dir), all.length)];
            return true;
        }
        if (QuickCommandRegistry.isDoorOrder(pipelineId)) {
            Enum<?>[] all = doorValues(pipelineId);
            Enum<?> next = all[Math.floorMod(door(pipelineId).ordinal() + Integer.signum(dir), all.length)];
            if (next instanceof Side side) stackSide = side;
            else breachMethod = (BreachMethod) next;
            return true;
        }
        if (isAirLeaf(pipelineId)) {
            PlaneAttackMode[] all = PlaneAttackMode.values();
            airMode = all[Math.floorMod(airMode.ordinal() + Integer.signum(dir), all.length)];
            return true;
        }
        if (isMinefieldLeaf(pipelineId)) {
            int n = minePool.size() + 1;
            if (n < 2) return false;
            mineIndex = Math.floorMod(mineIndex + Integer.signum(dir), n);
            return true;
        }
        return false;
    }

    /** Alt+scroll on the minefield leaf. */
    public static void stepShape(int dir) {
        MinefieldPlanner.ShapeChoice[] all = MinefieldPlanner.ShapeChoice.values();
        shape = all[Math.floorMod(shape.ordinal() + Integer.signum(dir), all.length)];
    }

    public static String concreteId(String pipelineId) {
        if (QuickCommandRegistry.ID_QUICK_DEPLOY_EQUIPMENT.equals(pipelineId)) {
            return QuickCommandRegistry.deployEquipmentId(manNow);
        }
        if (isPlaneRoleLeaf(pipelineId)) return QuickCommandRegistry.planeRoleId(planeRole);
        if (QuickCommandRegistry.ID_QUICK_STACK_UP.equals(pipelineId)) return QuickCommandRegistry.stackUpId(stackSide);
        if (QuickCommandRegistry.ID_QUICK_BREACH.equals(pipelineId)) return QuickCommandRegistry.breachId(breachMethod);
        if (isAirLeaf(pipelineId)) return QuickCommandRegistry.supportAirId(airMode);
        if (isMinefieldLeaf(pipelineId)) {
            String item = mineIndex == 0 ? QuickMinefieldPipeline.AUTO : minePool.get(mineIndex - 1);
            return QuickMinefieldPipeline.id(shape.ordinal(), item);
        }
        return pipelineId;
    }

    public static String label(String pipelineId) {
        String key = QuickCommandRegistry.labelKey(pipelineId) + ".picked";
        if (QuickCommandRegistry.ID_QUICK_DEPLOY_EQUIPMENT.equals(pipelineId)) {
            return I18n.get(key, I18n.get(manValueKey()));
        }
        if (isPlaneRoleLeaf(pipelineId)) return I18n.get(key, planeRoleName());
        if (isAirLeaf(pipelineId)) return I18n.get(key, airModeName());
        if (QuickCommandRegistry.isDoorOrder(pipelineId)) return I18n.get(key, doorName(pipelineId));
        if (isCommanderLeaf(pipelineId)) return I18n.get(key, commanderLevelName());
        return I18n.get(key, mineName());
    }

    public static String icon(String pipelineId, String fallback) {
        if (QuickCommandRegistry.ID_QUICK_DEPLOY_EQUIPMENT.equals(pipelineId)) return manNow ? "⚒" : "⚓";
        if (isPlaneRoleLeaf(pipelineId)) {
            return switch (planeRole) {
                case AUTO -> fallback;
                case CAS -> "\u2316";
                case FIGHTER -> "\u2708";
            };
        }
        return fallback;
    }

    private static Enum<?> door(String pipelineId) {
        return QuickCommandRegistry.ID_QUICK_STACK_UP.equals(pipelineId) ? stackSide : breachMethod;
    }

    private static Enum<?>[] doorValues(String pipelineId) {
        return door(pipelineId).getDeclaringClass().getEnumConstants();
    }

    private static String doorName(String pipelineId, Enum<?> value) {
        return I18n.get("gui.tacz_sewv.wheel.scale." + pipelineId + "." + value.name().toLowerCase(Locale.ROOT));
    }

    /** The picked side of Stack Up, or method of Breach. */
    public static String doorName(String pipelineId) {
        return doorName(pipelineId, door(pipelineId));
    }

    public static String widestDoorName(String pipelineId) {
        String widest = "";
        for (Enum<?> value : doorValues(pipelineId)) {
            String n = doorName(pipelineId, value);
            if (n.length() > widest.length()) widest = n;
        }
        return widest;
    }

    public static float doorFraction(String pipelineId) {
        return door(pipelineId).ordinal() / (float) (doorValues(pipelineId).length - 1);
    }

    public static String manValueKey() {
        return manNow ? "gui.tacz_sewv.wheel.scale.deploy.man" : "gui.tacz_sewv.wheel.scale.deploy.place";
    }

    public static PlaneRole planeRole() {
        return planeRole;
    }

    public static String planeRoleName() {
        return planeRoleName(planeRole);
    }

    public static String planeRoleName(PlaneRole role) {
        return I18n.get(QuickPlaneRolePipeline.roleKey(role));
    }

    public static String widestPlaneRoleName() {
        String widest = "";
        for (PlaneRole role : PlaneRole.values()) {
            String n = planeRoleName(role);
            if (n.length() > widest.length()) widest = n;
        }
        return widest;
    }

    public static CommanderLevel commanderLevel() {
        return commanderLevel;
    }

    /** The leaf opens on what the first commander among {@code units} is set to now. */
    public static void readCommanderLevel(Iterable<Integer> units) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        for (int id : units) {
            if (mc.level.getEntity(id) instanceof PmcCommanderEntity c) {
                commanderLevel = c.commanderLevel();
                return;
            }
        }
    }

    public static String commanderLevelName() {
        return commanderLevelName(commanderLevel);
    }

    private static String commanderLevelName(CommanderLevel level) {
        return I18n.get("gui.tacz_sewv.wheel.scale.commander." + level.key);
    }

    public static String widestCommanderLevelName() {
        String widest = "";
        for (CommanderLevel level : CommanderLevel.values()) {
            String n = commanderLevelName(level);
            if (n.length() > widest.length()) widest = n;
        }
        return widest;
    }

    public static PlaneAttackMode airMode() {
        return airMode;
    }

    public static String airModeName() {
        return airModeName(airMode);
    }

    private static String airModeName(PlaneAttackMode mode) {
        return I18n.get("gui.tacz_sewv.wheel.scale.air." + mode.name().toLowerCase(Locale.ROOT));
    }

    public static String widestAirModeName() {
        String widest = "";
        for (PlaneAttackMode mode : PlaneAttackMode.values()) {
            String n = airModeName(mode);
            if (n.length() > widest.length()) widest = n;
        }
        return widest;
    }

    public static boolean manNow() {
        return manNow;
    }

    public static String mineName() {
        return nameAt(mineIndex);
    }

    private static String nameAt(int index) {
        if (index == 0) return I18n.get("gui.tacz_sewv.wheel.scale.mine.auto");
        ResourceLocation rl = ResourceLocation.tryParse(minePool.get(index - 1));
        Item item = rl == null ? null : ForgeRegistries.ITEMS.getValue(rl);
        return item == null ? String.valueOf(rl) : item.getDescription().getString();
    }

    public static String widestMineName() {
        String widest = nameAt(0);
        for (int i = 1; i <= minePool.size(); i++) {
            String n = nameAt(i);
            if (n.length() > widest.length()) widest = n;
        }
        return widest;
    }

    public static float mineFraction() {
        int n = minePool.size();
        return n == 0 ? 0.0f : mineIndex / (float) n;
    }

    public static String shapeName() {
        return I18n.get("gui.tacz_sewv.wheel.scale.mine.shape." + shape.name().toLowerCase(Locale.ROOT));
    }
}
