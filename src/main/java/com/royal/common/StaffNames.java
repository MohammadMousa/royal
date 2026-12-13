package com.royal.common;

/**
 * SQL for a staff member's name in each language. A missing translation falls back to the other
 * language, then to the single stored name, so a client always has something to show.
 */
public final class StaffNames {
    private StaffNames() {}

    /** The English name of the user table alias, e.g. {@code en("cu")}. */
    public static String en(String alias) {
        return "COALESCE(" + alias + ".full_name_en, " + alias + ".full_name)";
    }

    public static String ar(String alias) {
        return "COALESCE(" + alias + ".full_name_ar, " + alias + ".full_name_en, " + alias + ".full_name)";
    }

    /** {@code <name>_en} and {@code <name>_ar} columns for the alias. */
    public static String columns(String alias, String name) {
        return en(alias) + " AS " + name + "_en, " + ar(alias) + " AS " + name + "_ar";
    }
}
