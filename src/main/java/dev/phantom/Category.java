package dev.phantom;

public enum Category {
    MOVEMENT(0xFF9B5CFF), OPENING(0xFFFF2E55), FARM(0xFF55DD66), PLACE(0xFF44AAFF), BREAK(0xFFFFAA33);
    public final int color;
    Category(int color) { this.color = color; }

    /** Order matters: a cow's footstep counts as FARM, not MOVEMENT. */
    public static Category of(String id) {
        if (id.matches("entity\\.(cow|pig|sheep|chicken|villager)\\..*")
                || id.matches(".*(crop|composter|hoe\\.till|bone_meal|piston|dispenser|sweet_berry).*")) return FARM;
        if (id.matches("block\\..*(chest|barrel|shulker_box|door|fence_gate)\\.(open|close)")) return OPENING;
        if (id.matches(".*\\.(step|swim|splash|small_fall|big_fall)") || id.matches(".*(elytra|teleport).*")) return MOVEMENT;
        if (id.startsWith("block.") && id.endsWith(".place")) return PLACE;
        if (id.startsWith("block.") && id.endsWith(".break")) return BREAK;
        return null;
    }
}
