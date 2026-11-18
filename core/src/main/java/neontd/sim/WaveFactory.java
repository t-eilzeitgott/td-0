package neontd.sim;

import java.util.ArrayList;
import java.util.List;
import neontd.math.Mathx;

/**
 * Erzeugt Wellen nach einer festen Kurve – für eigene Level, als Grundlage der handgebauten und für den
 * Endlosmodus.
 *
 * <p>Endlosmodus: Die Lebenspunkte wachsen quadratisch, ab Welle 100 zusätzlich exponentiell mit steigender Rate
 * (Welle 300: ~180K für einen Block, Welle 500: ~12 Mio., Welle 1000: ~4 Bio.). Was über {@link #HP_SPLIT} hinausgeht,
 * wird als {@link #toughness Härte} geführt, damit die int-Lebenspunkte nie überlaufen und es trotzdem keinen Deckel
 * gibt. Die <i>Anzahl</i> der Gegner ist nach oben begrenzt (Bildschirm und Rechenzeit), und die Belohnung pro
 * Abschuss wächst langsamer als die Last. Weil die Meisterstufen der Türme (siehe {@link UpgradeTrack}) und der
 * Schaden je Treffer begrenzt sind, endet jeder Lauf irgendwann: Der einfache Bot fällt um Welle 470, ein Bot mit
 * 30-fachem Schaden um Welle 740, selbst mit 1000-fachem Schaden vor Welle 1000 (siehe {@code EndlessProbe}).
 */
public final class WaveFactory {
    /** Ab dieser Welle (1-basiert) greifen Beschleunigung und Belohnungs-Skalierung des Endlosmodus. */
    public static final int ENDLESS_FROM = 21;
    /** Obergrenze für Lebenspunkte eines einzelnen Gegners. */
    public static final int MAX_HP = 1_000_000_000;

    /** Exponent der Prämien-Skalierung in Sechzehnteln (10/16 = 0,625). */
    private static final int REWARD_SIXTEENTHS = 10;
    /** Ab dieser Welle wachsen die Lebenspunkte zusätzlich exponentiell, mit von Welle zu Welle steigender Rate. */
    private static final int LATE_FROM = 100;
    /** Wachstum je Welle ab {@link #LATE_FROM}: {@code LATE_GROWTH + LATE_RAMP * (Welle - LATE_FROM)}. */
    static final double LATE_GROWTH = 0.010;
    static final double LATE_RAMP = 0.00002;
    /** Oberhalb davon wird die Last nicht mehr als Lebenspunkte, sondern als {@link #toughness Härte} geführt. */
    static final double HP_SPLIT = 10_000_000;
    /** Rechengrenze für die rohe Last (weit jenseits dessen, was Türme je schaffen). */
    private static final double RAW_LIMIT = 1.0e30;

    private WaveFactory() {
    }

    /** x hoch (k/16), nur mit Wurzeln – auf JVM und im Browser bitgleich. */
    static double powSixteenths(double x, int k) {
        double r = 1;
        double s = x;
        for (int bit = 8; bit >= 1; bit >>= 1) {
            s = Math.sqrt(s);
            if ((k & bit) != 0) {
                r *= s;
            }
        }
        return r;
    }

    /**
     * Ungekappte Last eines Standard-Gegners in Welle {@code wave} (1-basiert): quadratisch, ab Welle 100 zusätzlich
     * exponentiell mit wachsender Rate (1 % je Welle, je Welle 0,002 Prozentpunkte mehr). Nur Multiplikationen,
     * damit JVM und Browser bitgleich rechnen.
     */
    public static double rawHp(int wave) {
        double w = wave - 1;
        double v = 10 * (1 + 0.21 * w + 0.0175 * w * w);
        for (int i = LATE_FROM; i < wave && v < RAW_LIMIT; i++) {
            v *= 1 + LATE_GROWTH + LATE_RAMP * (i - LATE_FROM);
        }
        return Math.min(v, RAW_LIMIT);
    }

    /**
     * Härte der Gegner in Welle {@code wave}: Jeder Treffer wird durch diesen Faktor geteilt. 1 bis etwa Welle 500,
     * danach wächst die Last als Härte weiter, sodass die Lebenspunkte im int-Bereich bleiben und trotzdem kein
     * Deckel entsteht (früher: ab ~Welle 1150 kappten die HP bei 1 Mrd. und jeder ausgebaute Turm traf tödlich).
     */
    public static double toughness(int wave) {
        double v = rawHp(wave);
        return v > HP_SPLIT ? v / HP_SPLIT : 1;
    }

    /** Basis-Lebenspunkte eines Standard-Gegners in Welle {@code wave} (1-basiert), ohne die {@link #toughness Härte}. */
    public static int baseHp(int wave) {
        double v = rawHp(wave);
        return clampHp(v > HP_SPLIT ? HP_SPLIT : v);
    }

    public static int hp(EnemyType type, int wave) {
        return clampHp(baseHp(wave) * type.hpMul);
    }

    /** Lebenspunkte auf den gültigen Bereich bringen (1 bis {@link #MAX_HP}). */
    public static int clamped(double v) {
        return clampHp(v);
    }

    /** Belohnung für einen Abschuss in Welle {@code wave} (wächst im Endlosmodus mit den Lebenspunkten). */
    public static int reward(EnemyType type, int wave) {
        return scaled(type.reward, rewardScale(wave));
    }

    private static int clampHp(double v) {
        return v >= MAX_HP ? MAX_HP : Math.max(1, Mathx.roundToInt(v));
    }

    /**
     * Faktor auf Abschuss- und Wellenprämien: 1 bis Welle 20, danach (HP/HP₂₀)^0,625. Die Prämien wachsen also
     * deutlich langsamer als die Lebenspunkte; den Rest muss der Spieler über kluges Ausbauen der Meisterstufen
     * herausholen.
     */
    public static double rewardScale(int wave) {
        if (wave < ENDLESS_FROM) {
            return 1;
        }
        double x = rawHp(wave) / rawHp(ENDLESS_FROM - 1);
        return powSixteenths(x, REWARD_SIXTEENTHS);
    }

    public static int bonus(int wave) {
        return scaled(50 + 5 * wave, rewardScale(wave));
    }

    private static int scaled(int base, double scale) {
        double v = base * scale;
        return v >= 1.0e9 ? 1_000_000_000 : Math.max(1, Mathx.roundToInt(v));
    }

    /** Eine Welle der generierten Kurve (1-basiert). */
    public static WaveDef wave(int wave) {
        double rs = rewardScale(wave);
        // Im Endlosmodus wird dichter gespawnt, damit eine Welle nicht ewig dauert.
        double pace = wave >= ENDLESS_FROM ? 0.8 : 1.0;
        WaveDef w = new WaveDef().bonus(bonus(wave));
        // Elite-Gegner (Schild, Panzerung, Heilung, Phasen) ersetzen einen Teil der Blöcke, damit die Gesamtlast einer
        // Welle gleich bleibt: Jeder Elite-Gegner zählt so viel wie seine Lebenspunkte in Blöcken.
        int blocks = Math.min(36, 6 + 2 * wave);
        int shields = wave >= 7 && wave % 3 == 1 ? Math.min(14, 2 + (wave - 7) / 2) : 0;
        int healers = wave >= 10 && wave % 5 == 0 && wave % 10 != 0 ? Math.min(4, 1 + wave / 25) : 0;
        int armored = wave >= 12 && wave % 3 == 0 ? Math.min(10, 1 + (wave - 12) / 3) : 0;
        int ghosts = wave >= 15 && wave % 4 == 3 ? Math.min(16, 4 + (wave - 15) / 2) : 0;
        double load = shields * (EnemyType.SHIELD.hpMul + EnemyType.SHIELD_FRACTION)
                + healers * EnemyType.HEALER.hpMul + armored * EnemyType.ARMORED.hpMul * 1.3
                + ghosts * EnemyType.GHOST.hpMul;
        blocks = Math.max(4, blocks - (int) Math.ceil(load));
        w.add(EnemyType.BLOCK, blocks, Math.max(0.35, 1.1 - 0.03 * wave) * pace, 0,
                hp(EnemyType.BLOCK, wave), scaled(EnemyType.BLOCK.reward, rs));
        if (shields > 0) {
            w.add(EnemyType.SHIELD, shields, 1.0 * pace, 2.5, hp(EnemyType.SHIELD, wave),
                    scaled(EnemyType.SHIELD.reward, rs));
        }
        if (healers > 0) {
            w.add(EnemyType.HEALER, healers, 2.2 * pace, 1.5, hp(EnemyType.HEALER, wave),
                    scaled(EnemyType.HEALER.reward, rs));
        }
        if (armored > 0) {
            w.add(EnemyType.ARMORED, armored, 2.0 * pace, 3.5, hp(EnemyType.ARMORED, wave),
                    scaled(EnemyType.ARMORED.reward, rs));
        }
        if (ghosts > 0) {
            w.add(EnemyType.GHOST, ghosts, 0.6 * pace, 5.0, hp(EnemyType.GHOST, wave),
                    scaled(EnemyType.GHOST.reward, rs));
        }
        if (wave >= 3) {
            w.add(EnemyType.DART, Math.min(30, 3 + wave), 0.55 * pace, 2.0, hp(EnemyType.DART, wave),
                    scaled(EnemyType.DART.reward, rs));
        }
        if (wave >= 6 && wave % 2 == 0) {
            w.add(EnemyType.SPLIT, Math.min(12, 2 + wave / 3), 1.4 * pace, 3.0, hp(EnemyType.SPLIT, wave),
                    scaled(EnemyType.SPLIT.reward, rs));
        }
        if (wave >= 8) {
            w.add(EnemyType.TANK, Math.min(12, 1 + (wave - 8) / 3), 2.5 * pace, 4.0, hp(EnemyType.TANK, wave),
                    scaled(EnemyType.TANK.reward, rs));
        }
        if (wave % 10 == 0) {
            w.add(EnemyType.BOSS, Math.min(5, 1 + wave / 30), 6.0, 6.0, hp(EnemyType.BOSS, wave),
                    scaled(EnemyType.BOSS.reward, rs));
        }
        if (wave >= ENDLESS_FROM) {
            // Abwechslung: jede vierte Welle ein Schwarm, jede vierte (versetzt) ein Dart-Ansturm.
            if (wave % 4 == 0) {
                w.add(EnemyType.MINI, 28, 0.16, 1.0, hp(EnemyType.MINI, wave), scaled(EnemyType.MINI.reward, rs));
            } else if (wave % 4 == 2) {
                w.add(EnemyType.DART, 18, 0.22, 8.0, hp(EnemyType.DART, wave), scaled(EnemyType.DART.reward, rs));
            }
        }
        return w;
    }

    /** Wie {@link #wave(int)}, mit einem Schwierigkeitsfaktor auf alle Lebenspunkte (schwerere Level). */
    public static WaveDef wave(int wave, double hpMul) {
        WaveDef d = wave(wave);
        return hpMul == 1 ? d : scaleHp(d, hpMul);
    }

    /** Kopie einer Welle mit mit {@code mul} multiplizierten Lebenspunkten (begrenzt auf {@link #MAX_HP}). */
    public static WaveDef scaleHp(WaveDef d, double mul) {
        WaveDef r = new WaveDef().bonus(d.bonus);
        for (WaveDef.Group g : d.groups) {
            r.groups.add(new WaveDef.Group(g.type, g.count, g.interval, g.delay, clampHp(g.hp * mul), g.path, g.reward));
        }
        return r;
    }

    public static List<WaveDef> generate(int count) {
        return generate(count, 1);
    }

    public static List<WaveDef> generate(int count, double hpMul) {
        List<WaveDef> list = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            list.add(wave(i, hpMul));
        }
        return list;
    }
}
