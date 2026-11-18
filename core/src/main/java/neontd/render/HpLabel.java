package neontd.render;

import neontd.sim.Enemy;

/** Kurze, gut lesbare Zahlenbeschriftung für Lebenspunkte (1.2K, 15K, 2.3M). */
public final class HpLabel {
    private HpLabel() {
    }

    public static String format(int hp) {
        if (hp < 1000) {
            return Integer.toString(Math.max(0, hp));
        }
        if (hp < 10000) {
            return (hp / 1000) + "." + ((hp % 1000) / 100) + "K";
        }
        if (hp < 1000000) {
            return (hp / 1000) + "K";
        }
        if (hp < 1000000000) {
            return hp < 10000000 ? (hp / 1000000) + "." + ((hp % 1000000) / 100000) + "M" : (hp / 1000000) + "M";
        }
        return (hp / 1000000000) + "." + ((hp % 1000000000) / 100000000) + "B";
    }

    private static final String[] BIG = {"B", "T", "Qa", "Qi", "Sx", "Sp", "Oc", "No", "Dc"};

    /** Wie {@link #format(int)}, auch für Lasten jenseits des int-Bereichs (Härte im späten Endlosmodus). */
    public static String format(double hp) {
        if (hp < 1_000_000_000.0) {
            return format((int) Math.max(0, hp));
        }
        double scale = 1_000_000_000.0;
        int i = 0;
        while (i < BIG.length - 1 && hp >= scale * 1000) {
            scale *= 1000;
            i++;
        }
        double x = hp / scale;
        if (x >= 1000) {
            return ">999" + BIG[i];
        }
        if (x >= 10) {
            return (int) x + BIG[i];
        }
        int tenths = (int) Math.floor(x * 10);
        return (tenths / 10) + "." + (tenths % 10) + BIG[i];
    }

    /** Beschriftung des Gegners; wird nur neu gebaut, wenn sich die Lebenspunkte geändert haben. */
    public static String of(Enemy e) {
        if (e.hpLabelValue != e.hp) {
            e.hpLabelValue = e.hp;
            e.hpLabel = e.toughness == 1 ? format(e.hp) : format(e.effectiveHp());
        }
        return e.hpLabel;
    }
}
