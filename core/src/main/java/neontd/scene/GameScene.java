package neontd.scene;

import java.util.ArrayList;
import java.util.List;
import neontd.app.App;
import neontd.fx.Effects;
import neontd.gfx.Colors;
import neontd.gfx.Gfx;
import neontd.gfx.Icons;
import neontd.gfx.Icons.Icon;
import neontd.gfx.Neon;
import neontd.gfx.Theme;
import neontd.gfx.UprightGfx;
import neontd.level.LevelDef;
import neontd.level.Levels;
import neontd.level.Worlds;
import neontd.math.Mathx;
import neontd.physics.FixedTimestep;
import neontd.progress.Arena;
import neontd.progress.Medals;
import neontd.progress.Metric;
import neontd.progress.Progress;
import neontd.render.EnemyArt;
import neontd.render.GameFx;
import neontd.render.HpLabel;
import neontd.render.TowerArt;
import neontd.render.WorldView;
import neontd.save.Leaderboard;
import neontd.save.RunSave;
import neontd.sim.EnemyType;
import neontd.sim.Special;
import neontd.sim.Tower;
import neontd.sim.TowerType;
import neontd.sim.UpgradeTrack;
import neontd.sim.WaveDef;
import neontd.sim.WaveFactory;
import neontd.sim.World;
import neontd.sim.WorldSnapshot;
import neontd.ui.Button;
import neontd.ui.Draw;
import neontd.ui.Easing;
import neontd.ui.Fmt;
import neontd.ui.Kit;
import neontd.ui.Smooth;
import neontd.ui.Spring;
import neontd.ui.Ui;
import neontd.ui.Viewport;

/**
 * Die eigentliche Spielszene: Karte mit Simulation, HUD, Turm-Shop (Ziehen oder Tippen), Upgrade-Panel,
 * Wellenstart, Tempo, Pause sowie Sieg- und Niederlage-Anzeige.
 *
 * <p>Das Layout kommt aus {@link GameLayout}: Auf Laptop und Tablet eine feste Seitenleiste bzw. ein gestapeltes
 * Hochformat, auf dem Handy eine schmale, <b>einklappbare</b> Leiste – im Hochformat mit um 90° gedrehter Karte, damit
 * sie die Höhe füllt. Mit Profil: gesperrte Türme, XP und Level, Endlosmodus, Speichern und Fortsetzen.
 */
public final class GameScene extends Scene {
    private enum Overlay { NONE, PAUSE, WON, LOST, SPECIAL }

    private static final double[] SPEEDS = {1, 2, 3};
    private static final double[] SPEEDS_ENDLESS = {1, 2, 3, 5};
    private static final String RAIL_KEY = "neontd.ui.rail";
    /** Abstand der automatischen Zwischenspeicherung (Sekunden). */
    private static final double AUTOSAVE = 3;

    private final LevelDef level;
    /** Wenn gesetzt, kehrt "Zurück" zum Editor mit diesem Level zurück (Testspiel). */
    private final LevelDef editorReturn;
    /** Nur im normalen Spiel zählen XP, Rekorde und Speicherstände – das Testspiel aus dem Editor bleibt folgenlos. */
    private final boolean progressOn;
    private final Progress progress;
    private final RunSave resumeFrom;
    /** Wurde dieses Spiel direkt im Endlosmodus begonnen (für "Nochmal")? */
    private final boolean startedEndless;

    private final Effects fx = new Effects();
    private final Listener listener = new Listener(fx);
    private final World world;
    private final FixedTimestep stepper = new FixedTimestep(World.STEP, 8);
    private final GameLayout lay = new GameLayout();
    private final UprightGfx upright = new UprightGfx();

    private final Ui ui = new Ui();
    private final Ui overlayUi = new Ui();
    private final Button[] cards = new Button[GameLayout.TOWERS];
    /** Die Türme im Shop in Anzeigereihenfolge: erst die Grundtürme, dann die gekauften Elite-Türme. */
    private final List<TowerType> shopList = new ArrayList<>();
    private int shopPage;
    private Button pagerBtn;
    private Button specialBtn;
    /** Auswahl der Spezial-Upgrades (Overlay) mit Seitenzahl. */
    private final List<Special> specialOptions = new ArrayList<>();
    /** Die beiden Ausbaupfade des gewählten Turms (leer bei Elite-Türmen). */
    private final List<neontd.sim.Branch> branchOptions = new ArrayList<>();
    private int specialPage;
    private double crystalsAtStart;
    private int crystalsWave;
    private Button startBtn;
    private Button speedBtn;
    private Button pauseBtn;
    private Button autoBtn;
    private Button toggleBtn;
    private final Button[] trackBtns = new Button[3];
    private Button sellBtn;
    private Button modeBtn;

    // Layout-Zustand
    private boolean portrait;
    private boolean railWanted = true;
    private final Smooth railT = new Smooth(1, 11);
    private double laidOutRail = -1;
    private boolean laidOutSelected;

    // Spielzustand
    private int speedIndex;
    private Overlay overlay = Overlay.NONE;
    private double overlayIn;
    private double endDelay;
    private Tower selected;
    private Tower hoverTower;
    private TowerType placing;
    private double ghostX;
    private double ghostY;
    private boolean ghostOnMap;
    private boolean ghostValid;
    private boolean touchMode;
    private boolean cardDown;
    private boolean dragging;
    private TowerType dragType;
    private double dragX0;
    private double dragY0;
    private boolean mapPressed;
    /** Touch: Der Turm schwebt an seiner Stelle und wird erst mit dem Haken fest gebaut. */
    private boolean pending;
    /** Der schwebende Turm wird direkt gegriffen und mit dem Finger gezogen (ohne Sprung). */
    private boolean grabbing;
    private double grabDX;
    private double grabDY;
    /** Angezeigte (weich nachgeführte) Position des schwebenden Turms. */
    private double shownX;
    private double shownY;
    private boolean shownInit;
    private double sellArmed;
    private double time;
    private double celebrate;
    private int labelWave = -1;
    private boolean labelEndless;
    private Button pressedPanel;

    // Profil und Speichern
    private int killsCommitted;
    private int xpRun;
    private final int levelAtStart;
    private double saveTimer;
    private boolean saveSoon;
    private boolean ended;
    private boolean newRecord;
    private String medalText = "";
    /** Sterne dieses Siegs (0–3). */
    private int starsRun;

    // Arena (Wettkampf der Woche)
    /** Die Arena dieses Laufs oder {@code null} im normalen Spiel. */
    private final Arena arena;
    /** Antwort des Servers auf den beendeten Lauf ({@code null}, solange sie aussteht). */
    private Leaderboard.ArenaResult arenaResult;
    private boolean arenaSubmitted;
    /** Rangliste der Woche (für Live-Platz und Zwischenzeiten) und der eigene Bestlauf. */
    private List<Leaderboard.ArenaEntry> arenaList;
    private long[] pbSplits = new long[0];
    private long pbScore;
    /** Live-Platz (1-basiert, 0 = unbekannt) und wie viele Spieler es gibt. */
    private int liveRank;
    private int livePlayers;
    private double rankCheck;
    /** Zwischenzeit nach der letzten Welle (z. B. "+1,2K vs Mia"). */
    private String splitText;
    private String splitText2;
    private int splitColor;
    private int splitColor2;
    private double splitTime;
    private final Smooth scoreShown = new Smooth(0, 9);
    private double scorePulse;
    /** Ein Speicherstand existiert nur, weil die App in den Hintergrund ging; beim Weiterspielen wird er verworfen. */
    private boolean arenaSaveOpen;
    private boolean suspending;
    private boolean lastEarly;

    // Anzeige
    private final Smooth moneyShown = new Smooth(0, 9);
    private final Smooth livesPulse = new Smooth(0, 6);
    private double moneyDeny;
    private String bannerTitle;
    private String bannerSub;
    private int bannerColor;
    private double bannerTime;
    private double bannerTotal = 2.4;
    private boolean introBanner;
    private String toast;
    private int toastColor;
    private double toastTime;

    // Schwebende Oberfläche: Federn für organische Bewegungen
    /** Auftritt des Turm-Popovers (wächst aus dem Turm heraus). */
    private final Spring popT = Spring.soft(0);
    /** Gleiten des Popovers, wenn ein anderer Turm gewählt wird (Versatz zur Zielposition). */
    private final Spring popDX = Spring.calm(0);
    private final Spring popDY = Spring.calm(0);
    /** Reichweitenkreis blüht beim Wählen auf. */
    private final Spring rangeT = Spring.soft(0);
    /** Turmleiste gleitet weg, solange ein Turm gewählt ist. */
    private final Spring dockT = Spring.soft(1);
    /** Kacheln heben sich dem Finger entgegen; Leiste der Kacheln merkt sich, ob sich ein Turm leisten lässt. */
    private final Spring[] cardLift = new Spring[GameLayout.TOWERS];
    private final boolean[] cardCan = new boolean[GameLayout.TOWERS];
    private final double[] cardFlash = new double[GameLayout.TOWERS];
    /** Kleiner Hüpfer der Start-Pille, wenn sich ihre Beschriftung ändert, und der Tempo-Taste. */
    private final Spring startPop = Spring.bouncy(0);
    private final Spring speedPop = Spring.bouncy(0);
    /** Aufleuchten einer Upgrade-Kachel nach dem Kauf. */
    private final double[] trackFlash = new double[3];
    private final Spring[] trackPop = new Spring[3];
    private final double[] trackShake = new double[3];
    /** Hinweis-Pille gleitet von unten herein. */
    private final Spring toastT = Spring.soft(0);
    /** Haken und Kreuz am schwebenden Turm springen auf. */
    private final Spring confirmT = Spring.bouncy(0);
    /** Blatt der Einblendung (Pause, Sieg, Niederlage) federt herein. */
    private final Spring sheetT = Spring.soft(0);
    /** Zahlen in der Kopfzeile hüpfen bei Gewinn. */
    private final Spring moneyPop = Spring.bouncy(0);
    private double moneyGain;
    private double lastMoney;
    private final Spring heartPop = Spring.bouncy(0);
    private final Smooth hudFade = new Smooth(1, 12);
    /** Fortschritt der laufenden Welle (größte Gegnerzahl seit dem Start). */
    private int waveMax;
    private final Smooth waveProg = new Smooth(0, 6);
    private boolean confirmShown;

    public GameScene(App app, LevelDef level) {
        this(app, level, null, false, null);
    }

    public GameScene(App app, LevelDef level, LevelDef editorReturn) {
        this(app, level, editorReturn, false, null);
    }

    /** Neues Spiel direkt im Endlosmodus. */
    public static GameScene endless(App app, LevelDef level) {
        return new GameScene(app, level, null, true, null);
    }

    /** Setzt einen gespeicherten Lauf fort (startet in der Pause). */
    public static GameScene resume(App app, LevelDef level, RunSave run) {
        return new GameScene(app, level, null, false, run);
    }

    /** Ein Arena-Lauf (neu oder – nach dem Wegwischen der App – fortgesetzt). */
    public static GameScene arena(App app, Arena a, RunSave resume) {
        return new GameScene(app, a.build(), null, false, resume, a);
    }

    private GameScene(App app, LevelDef level, LevelDef editorReturn, boolean endless, RunSave resume) {
        this(app, level, editorReturn, endless, resume, null);
    }

    private GameScene(App app, LevelDef level, LevelDef editorReturn, boolean endless, RunSave resume, Arena arena) {
        super(app);
        this.arena = arena;
        this.level = level;
        this.editorReturn = editorReturn;
        this.progressOn = editorReturn == null;
        this.progress = app.progress;
        this.resumeFrom = resume;
        this.startedEndless = endless;
        this.levelAtStart = progress.level();
        LevelDef run = level;
        if (arena != null) {
            // Arena: für alle gleich – keine Startboni, keine Forschung
            run = level;
        } else if (progressOn && resume == null) {
            // Dauerhafter Startbonus aus dem Spielerlevel (Geld und Leben).
            run = level.copy();
            run.startMoney += progress.startMoneyBonus();
            run.startLives += progress.startLivesBonus();
        } else if (progressOn) {
            run = level.copy();
            run.startLives += progress.startLivesBonus();
        }
        this.world = new World(run, listener);
        world.arena = arena != null;
        if (progressOn) {
            if (arena == null) {
                world.setPerks(progress.perks());
            }
            crystalsAtStart = progress.crystalsEarned;
            if (resume == null) {
                progress.addMetric(Metric.PLAYS, 1);
            }
        }
        refreshShopList();
        if (endless || arena != null) {
            world.enableEndless();
        }
        if (resume != null && resume.snapshot != null) {
            world.restore(resume.snapshot);
            killsCommitted = world.kills;
            arenaSaveOpen = arena != null;
        }
        if (arena != null) {
            pbScore = app.board.arenaBest(arena.id);
            pbSplits = app.board.arenaBestSplits(arena.id);
            scoreShown.snap(world.score);
            List<Leaderboard.ArenaEntry> cached = app.board.cachedArena(arena.id);
            if (cached != null) {
                arenaList = cached;
            }
            app.board.arenaList(arena.id, false, l -> {
                if (l != null) {
                    arenaList = l;
                    updateLiveRank(false);
                }
            });
        }
        String saved = app.platform.store().get(RAIL_KEY);
        railWanted = !"0".equals(saved);
        railT.snap(railWanted ? 1 : 0);
        moneyShown.snap(world.money);
        lastMoney = world.money;
        buildUi();
    }

    // ------------------------------------------------------------------------------------------ Aufbau

    private void buildUi() {
        for (int i = 0; i < 3; i++) {
            trackPop[i] = Spring.bouncy(0);
        }
        for (int i = 0; i < cards.length; i++) {
            cardLift[i] = Spring.bouncy(0);
            final int idx = i;
            Button b = new Button("", null, Theme.CYAN, null);
            b.painter = (g, btn) -> {
                TowerType type = cardType(idx);
                if (type != null) {
                    btn.color = type.color;
                    paintCard(g, btn, type, idx);
                }
            };
            b.appearAfter(0.15 + 0.07 * i);
            cards[i] = b;
        }
        pagerBtn = ui.add(new Button("", null, Theme.TEXT_DIM, this::flipShopPage));
        pagerBtn.painter = this::paintPager;
        startBtn = ui.add(new Button("START", Icon.PLAY, Theme.GREEN, this::startWave));
        startBtn.style = Button.Style.PRIMARY;
        speedBtn = ui.add(new Button("1x", null, Theme.CYAN, this::cycleSpeed));
        pauseBtn = ui.add(new Button("", Icon.PAUSE, Theme.TEXT, () -> setOverlay(Overlay.PAUSE)));
        autoBtn = ui.add(new Button("", Icon.LOOP, Theme.YELLOW, () -> {
            world.autoStart = !world.autoStart;
            showToast(world.autoStart ? "Automatischer Wellenstart AN" : "Automatischer Wellenstart AUS",
                    Theme.YELLOW);
            if (world.autoStart && world.readyForNextWave()) {
                startWave();
            }
        }));
        toggleBtn = ui.add(new Button("", Icon.UP, Theme.MUTED, this::toggleRail));
        toggleBtn.painter = this::paintToggle;
        startBtn.fontScale = 0.9;
        speedBtn.fontScale = 0.9;
        startBtn.painter = this::paintStart;
        speedBtn.painter = this::paintSpeed;
        autoBtn.painter = this::paintAuto;
        pauseBtn.painter = this::paintPause;
        for (int i = 0; i < 3; i++) {
            final UpgradeTrack track = UpgradeTrack.values()[i];
            Button b = new Button("", null, track.color, () -> buyUpgrade(track));
            b.painter = (g, btn) -> paintTrackRow(g, btn, track);
            trackBtns[i] = b;
        }
        specialBtn = new Button("AUSBAU", Icon.STAR, Theme.CRYSTAL, this::openSpecials);
        specialBtn.painter = this::paintSpecial;
        sellBtn = new Button("VERKAUFEN", Icon.GEM, Theme.MONEY, this::sellSelected);
        sellBtn.painter = this::paintSell;
        modeBtn = new Button("", Icon.TARGET, Theme.TEXT_DIM, () -> {
            if (selected != null) {
                selected.mode = selected.mode.next();
            }
        });
        modeBtn.painter = this::paintMode;
    }

    @Override
    public void onEnter() {
        if (resumeFrom != null) {
            showBanner(level.name.toUpperCase(), "Gespeicherter Lauf – Welle " + (world.waveIndex + 1), Theme.CYAN, 3.2);
            setOverlay(Overlay.PAUSE);
        } else if (arena != null) {
            showBanner("ARENA · " + arena.label(), level.name + " – " + arena.def.rule, Theme.ACCENT, 3.4);
            introBanner = true;
        } else if (world.endless) {
            showBanner("ENDLOS", "Wie weit kommst du?", Theme.MAGENTA, 3.2);
            introBanner = true;
        } else {
            showBanner(level.name.toUpperCase(), level.style != null
                    ? level.style.label + " – " + level.style.blurb : "Platziere Türme und starte die erste Welle",
                    Theme.CYAN, 3.2);
            introBanner = true;
        }
    }

    /** Das Begrüßungs-Banner verschwindet, sobald der Spieler loslegt, damit es nichts verdeckt. */
    private void dismissIntroBanner() {
        if (introBanner) {
            introBanner = false;
            bannerTime = Math.min(bannerTime, 0.45);
        }
    }

    // ---------------------------------------------------------------------------------------- Layout

    @Override
    public void layout() {
        applyLayout();
    }

    private void applyLayout() {
        double sx = selected != null ? selected.x : 0;
        double sy = selected != null ? selected.y : 0;
        lay.pages = pageCount();
        int shown = 0;
        for (int i = 0; i < GameLayout.TOWERS; i++) {
            if (cardType(i) != null) {
                shown++;
            }
        }
        lay.cards = pageCount() > 1 ? GameLayout.TOWERS : shown;
        lay.compute(app.vp, world.width, world.height, railT.value, selected != null, sx, sy);
        laidOutRail = railT.value;
        laidOutSelected = selected != null;
        portrait = lay.mode == GameLayout.Mode.STACKED || lay.mode == GameLayout.Mode.COMPACT_PORT;
        boolean compact = lay.compact();

        startBtn.bounds(lay.start.x, lay.start.y, lay.start.w, lay.start.h);
        speedBtn.bounds(lay.speed.x, lay.speed.y, lay.speed.w, lay.speed.h);
        autoBtn.bounds(lay.auto.x, lay.auto.y, lay.auto.w, lay.auto.h);
        pauseBtn.bounds(lay.pause.x, lay.pause.y, lay.pause.w, lay.pause.h);
        toggleBtn.bounds(lay.toggle.x, lay.toggle.y, lay.toggle.w, lay.toggle.h);
        // Das Upgrade-Popover schwebt am Turm – Kopf- und Steuerzeile bleiben immer erreichbar.
        boolean panelCoversCtrl = false;
        boolean extras = lay.showExtras;
        speedBtn.visible = extras;
        autoBtn.visible = extras;
        pauseBtn.visible = lay.mode == GameLayout.Mode.COMPACT_PORT || extras;
        boolean startVisible = !panelCoversCtrl;
        startBtn.visible = startVisible;
        toggleBtn.visible = lay.showToggle && startVisible;
        // Schmale Kacheln bekommen eigene, kompakte Darstellung.
        Button.Painter startPainter = compact && lay.start.w < lay.start.h * 1.2 ? this::paintStartTile : this::paintStart;
        startBtn.painter = startPainter;
        for (int i = 0; i < cards.length; i++) {
            cards[i].bounds(lay.tiles[i].x, lay.tiles[i].y, lay.tiles[i].w, lay.tiles[i].h);
            boolean sliding = lay.mode == GameLayout.Mode.COMPACT_PORT && lay.showTiles;
            cards[i].visible = (tilesVisible() || sliding) && cardType(i) != null;
        }
        pagerBtn.bounds(lay.pager.x, lay.pager.y, lay.pager.w, lay.pager.h);
        pagerBtn.visible = tilesVisible() && pageCount() > 1;
        layoutUpgradePanel();
        layoutOverlay();
    }

    /** Baut die Liste der Turm-Kacheln neu: Grundtürme immer, Elite-Türme nur, wenn sie gekauft sind (im Editor-Test alle). */
    private void refreshShopList() {
        shopList.clear();
        if (arena != null) {
            for (TowerType t : arena.def.pool) {
                shopList.add(t);
            }
            shopPage = 0;
            return;
        }
        for (TowerType t : TowerType.values()) {
            if (t.tier == 1 || !progressOn || progress.ownedTowers.contains(t.name())) {
                shopList.add(t);
            }
        }
        shopPage = Math.min(shopPage, Math.max(0, pageCount() - 1));
    }

    private int pageCount() {
        return Math.max(1, (shopList.size() + GameLayout.TOWERS - 1) / GameLayout.TOWERS);
    }

    /** Der Turm auf Kachel {@code i} der aktuellen Seite oder {@code null}. */
    private TowerType cardType(int i) {
        int k = shopPage * GameLayout.TOWERS + i;
        return k >= 0 && k < shopList.size() ? shopList.get(k) : null;
    }

    private void flipShopPage() {
        shopPage = (shopPage + 1) % pageCount();
        cancelPlacing();
        applyLayout();
    }

    private void paintPager(Gfx g, Button b) {
        double w = b.w;
        double h = b.h;
        double hv = b.hover.value;
        if (hv > 0.01 || b.press.value > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, Math.min(w, h) * 0.3, Colors.withAlpha(0xFFFFFF, 0.06 * hv + 0.08 * b.press.value));
        }
        String t = (shopPage + 1) + "/" + pageCount();
        if (h > w * 1.2) {
            Icons.draw(g, Icon.LOOP, 0, -h * 0.17, Math.min(w, h) * 0.24, Theme.MUTED, 0);
            g.text(t, 0, h * 0.22, Math.max(8, Math.min(w * 0.36, h * 0.18)), Theme.TEXT, Gfx.ALIGN_CENTER, true);
        } else if (w < h * 3.4) {
            double fs = Math.max(8, Math.min(h * 0.5, w * 0.3));
            Icons.draw(g, Icon.LOOP, -w * 0.28, 0, Math.min(h * 0.28, w * 0.12), Theme.MUTED, 0);
            g.text(t, w * 0.12, 0, fs, Theme.TEXT, Gfx.ALIGN_CENTER, true);
        } else {
            double fs = Math.max(8, Math.min(h * 0.46, w * 0.34));
            Icons.draw(g, Icon.LOOP, -w * 0.3, 0, Math.min(h * 0.28, w * 0.1), Theme.MUTED, 0);
            g.text("Seite " + t, w * 0.06, 0, fs, Theme.TEXT, Gfx.ALIGN_CENTER, true);
        }
    }

    private boolean tilesVisible() {
        switch (lay.mode) {
            case DOCKED:
                return selected == null;
            case STACKED:
                return !lay.panelReplacesTiles;
            case COMPACT_LAND:
                return lay.showTiles;
            default:
                return lay.showTiles && !lay.panelReplacesTiles;
        }
    }

    private void layoutUpgradePanel() {
        double u = app.vp.u;
        GameLayout.Rect p = lay.panel;
        switch (lay.mode) {
            case COMPACT_LAND: {
                double k = lay.k;
                double gap = 4 * k;
                double rs = p.h / ((34 + 3 * 52 + 34 + 34 + 38 + 6 * 4) * k);
                double y = p.y + (34 * k + gap) * rs;
                for (int i = 0; i < 3; i++) {
                    trackBtns[i].bounds(p.x, y, p.w, 52 * k * rs);
                    y += 52 * k * rs + gap;
                }
                specialBtn.bounds(p.x, y, p.w, 34 * k * rs);
                y += 34 * k * rs + gap;
                modeBtn.bounds(p.x, y, p.w, 34 * k * rs);
                y += 34 * k * rs + gap;
                sellBtn.bounds(p.x, y, p.w, 38 * k * rs);
                break;
            }
            case COMPACT_PORT: {
                // Popover: Kopf (Turm, Stufe, Zielmodus), drei Upgrade-Kacheln, darunter Ausbau und Verkaufen
                double k = lay.k;
                double gap = 4 * k;
                double hh = GameLayout.POP_HEAD * k;
                double th = GameLayout.POP_TRACK * k;
                double ah = GameLayout.POP_ACTION * k;
                double mw = Math.min(132 * k, p.w * 0.38);
                modeBtn.bounds(p.x + p.w - mw, p.y, mw, hh);
                double y = p.y + hh + gap;
                double w = (p.w - 2 * gap) / 3;
                for (int i = 0; i < 3; i++) {
                    trackBtns[i].bounds(p.x + i * (w + gap), y, w, th);
                }
                y += th + 6 * k;
                double sw = (p.w - gap) * 0.56;
                specialBtn.bounds(p.x, y, sw, ah);
                sellBtn.bounds(p.x + sw + gap, y, p.w - sw - gap, ah);
                break;
            }
            default: {
                double gap = 6 * u;
                double rows = 6.2;
                double rowH = Math.min(58 * u, (p.h - gap * 5) / rows);
                double y = p.y;
                sellBtn.bounds(p.x + p.w * 0.52, y, p.w * 0.48, rowH * 0.8);
                y += rowH * 0.8 + gap;
                for (int i = 0; i < 3; i++) {
                    trackBtns[i].bounds(p.x, y, p.w, rowH);
                    y += rowH + gap;
                }
                specialBtn.bounds(p.x, y, p.w, rowH * 0.78);
                y += rowH * 0.78 + gap;
                modeBtn.bounds(p.x, y, p.w, rowH * 0.78);
                break;
            }
        }
    }

    /** Maße des Blatts der Einblendung (Pause, Sieg, Niederlage): {x, y, w, h, Tastenhöhe, unterer Innenrand}. */
    private double[] sheetBox() {
        Viewport vp = app.vp;
        double u = vp.u;
        int n = overlayUi.buttons.size();
        double sw = Math.min(vp.w, 520 * u);
        double bottomPad = Math.max(vp.insetB, 8 * u) + 16 * u;
        boolean tight = sheetTight();
        double bh = tight ? 40 * u : Math.min(Kit.BUTTON * u, Math.max(40 * u, (vp.safeH() - 300 * u) / Math.max(1, n) - 8 * u));
        double stats = overlay == Overlay.PAUSE ? 6 * u : (overlay == Overlay.WON ? (tight ? 140 : 172) * u : 70 * u);
        if (arena != null) {
            stats = overlay == Overlay.PAUSE ? 44 * u : 172 * u;
        }
        double sh = (tight ? 18 : 30) * u + (tight ? 36 : 44) * u + stats + 14 * u + n * (bh + (tight ? 4 : 8) * u) + bottomPad;
        double sy = vp.h - sh;
        double minTop = vp.insetT + 10 * u;
        if (sy < minTop) {
            sy = minTop;
            sh = vp.h - sy;
        }
        return new double[] {vp.w / 2 - sw / 2, sy, sw, sh, bh, bottomPad};
    }

    /** Wenig Höhe (Handy quer): Blatt kompakter. */
    private boolean sheetTight() {
        return app.vp.h < 560 * app.vp.u;
    }

    private void layoutOverlay() {
        if (overlay == Overlay.SPECIAL) {
            buildSpecialButtons();
            return;
        }
        double u = app.vp.u;
        double[] box = sheetBox();
        int n = overlayUi.buttons.size();
        double bw = Math.min(box[2], app.vp.safeW()) - 2 * Kit.MARGIN * u;
        double bh = box[4];
        double bottom = box[1] + box[3] - box[5];
        double bg = (sheetTight() ? 4 : 8) * u;
        for (int i = 0; i < n; i++) {
            double y = bottom - (n - i) * (bh + bg) + bg;
            overlayUi.buttons.get(i).bounds(app.vp.w / 2 - bw / 2, y, bw, bh);
        }
    }

    private double toWorldX(double sx, double sy) {
        return lay.worldX(sx, sy);
    }

    private double toWorldY(double sx, double sy) {
        return lay.worldY(sx, sy, world.height);
    }

    private boolean onMap(double sx, double sy) {
        return lay.onMap(sx, sy);
    }

    // ----------------------------------------------------------------------------------------- Aktionen

    private double[] speeds() {
        return world.endless ? SPEEDS_ENDLESS : SPEEDS;
    }

    private void startWave() {
        if (overlay != Overlay.NONE) {
            return;
        }
        dismissIntroBanner();
        boolean early = world.wouldBeEarly();
        if (!world.startNextWave()) {
            showToast("Keine weitere Welle", Theme.TEXT_DIM);
        } else if (early) {
            showToast("Vorlauf: doppelter Wellenbonus – wenn nichts durchkommt", Theme.ACCENT);
        }
    }

    private void cycleSpeed() {
        speedIndex = (speedIndex + 1) % speeds().length;
        speedBtn.label = (int) speeds()[speedIndex] + "x";
        speedPop.kick(9);
    }

    private void toggleRail() {
        railWanted = !railWanted;
        app.platform.store().put(RAIL_KEY, railWanted ? "1" : "0");
        if (!railWanted) {
            cancelPlacing();
        }
    }

    private boolean canBuild(TowerType t) {
        if (arena != null) {
            return arena.allows(t);
        }
        return !progressOn || progress.isUnlocked(t);
    }

    /** Wählt einen Turm zum Bauen aus – oder erklärt, warum er noch gesperrt ist. */
    private boolean beginPlacing(TowerType t, boolean showHint) {
        if (!canBuild(t)) {
            deny(t.label + " ab Spielerlevel " + t.unlockLevel);
            return false;
        }
        if (world.money < world.buildCost(t)) {
            deny("Zu wenig Geld für " + t.label);
            return false;
        }
        placing = t;
        select(null);
        ghostOnMap = false;
        if (showHint) {
            showToast(t.label + ": " + t.tagline + " – tippe auf die Karte", t.color);
        }
        return true;
    }

    // ------------------------------------------------------------------------------- Design-Bausteine

    /** Senkrechter Verlauf von {@code a0} (oben) nach {@code a1} (unten) in Schwarz – als Lese-Schleier über der Karte. */
    private static void scrim(Gfx g, double x, double y, double w, double h, double a0, double a1) {
        int n = 14;
        double step = h / n;
        for (int i = 0; i < n; i++) {
            double t = (i + 0.5) / n;
            double a = a0 + (a1 - a0) * t;
            if (a > 0.004) {
                g.fillRect(x, y + i * step, w, step + 0.6, Colors.withAlpha(0x000000, a));
            }
        }
    }

    /** Symbol und Text einer Schaltfläche, mittig. */
    private void buttonLabel(Gfx g, Button b, int iconColor, int textColor, double fs) {
        double w = b.w;
        double h = b.h;
        boolean hasIcon = b.icon != null;
        boolean hasText = b.label != null && !b.label.isEmpty();
        double is = hasIcon && !(b.label != null && !b.label.isEmpty()) ? Math.min(Math.min(w, h) * 0.3, 11 * app.vp.u)
                : Math.min(fs * 0.42, h * 0.2);
        double tw = hasText ? g.textWidth(b.label, fs, true) : 0;
        double gap = hasIcon && hasText ? fs * 0.45 : 0;
        double total = (hasIcon ? is * 2 : 0) + gap + tw;
        double k = total > w * 0.88 ? w * 0.88 / total : 1;
        double left = -total * k / 2;
        if (hasIcon) {
            Icons.draw(g, b.icon, left + is * k, 0, is * k, iconColor, 0);
            left += (is * 2 + gap) * k;
        }
        if (hasText) {
            g.text(b.label, left, 0, fs * k, textColor, Gfx.ALIGN_LEFT, true);
        }
    }

    /** Haupttaste als Pille in ihrer Farbe (wie {@link neontd.ui.Kit#primary}). */
    private void paintPill(Gfx g, Button b) {
        double w = b.w;
        double h = b.h;
        int c = Colors.lerp(Colors.lerp(b.color, 0xFFFFFF, 0.12 * b.hover.value), Colors.darken(b.color, 0.18), b.press.value);
        g.fillRoundRect(-w / 2, -h / 2, w, h, h / 2, c);
        buttonLabel(g, b, 0x000000, 0x000000, Math.min(h * 0.34, Kit.T_ROW * 1.06 * app.vp.u));
    }

    /** Nebenaktion ohne Fläche: farbiges Symbol, weißer Text, beim Drücken eine weiche Aufhellung. */
    private void paintPlain(Gfx g, Button b) {
        double w = b.w;
        double h = b.h;
        double k = Math.max(b.hover.value * 0.6, b.press.value);
        if (k > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, Math.min(h / 2, 16 * app.vp.u), Colors.withAlpha(0xFFFFFF, 0.08 * k));
        }
        buttonLabel(g, b, b.selected ? b.color : (b.label == null || b.label.isEmpty() ? Theme.TEXT : b.color),
                b.selected ? Colors.lighten(b.color, 0.3) : Theme.TEXT, Math.min(h * 0.36, Kit.T_ROW * app.vp.u));
    }

    /** Start-Pille: atmet, wenn die nächste Welle bereitsteht; während einer Welle füllt sie sich mit dem Fortschritt. */
    private void paintStart(Gfx g, Button b) {
        double w = b.w;
        double h = b.h;
        double pop = 1 + 0.045 * startPop.value;
        g.scale(pop, pop);
        int c = b.color;
        boolean running = world.activeWaves() > 0 && overlay == Overlay.NONE;
        boolean ready = b.enabled && world.readyForNextWave() && overlay == Overlay.NONE;
        double fs = Math.min(h * 0.34, Kit.T_ROW * 1.06 * app.vp.u);
        if (ready) {
            double br = 0.5 + 0.5 * Math.sin(time * 2.6);
            g.radialGlow(0, 0, w * (0.58 + 0.05 * br), Colors.withAlpha(c, 0.10 + 0.12 * br));
        }
        if (running) {
            // Glas mit Farbhauch, darin füllt sich die Welle von links
            g.fillRoundRect(-w / 2, -h / 2, w, h, h / 2, Colors.withAlpha(Colors.darken(c, 0.55), 0.92));
            double f = Mathx.clamp01(waveProg.value);
            if (f > 0.01) {
                g.fillRoundRect(-w / 2, -h / 2, Math.max(h, w * f), h, h / 2,
                        Colors.withAlpha(c, 0.30 + 0.12 * b.hover.value + 0.1 * b.press.value));
            }
            g.strokeRoundRect(-w / 2 + 0.5, -h / 2 + 0.5, w - 1, h - 1, h / 2, 1, Colors.withAlpha(c, 0.45));
            buttonLabel(g, b, Colors.lighten(c, 0.4), Colors.lighten(c, 0.55), fs);
            return;
        }
        int fill = Colors.lerp(Colors.lerp(c, 0xFFFFFF, 0.12 * b.hover.value), Colors.darken(c, 0.18), b.press.value);
        g.fillRoundRect(-w / 2, -h / 2 + 2.5 * app.vp.u, w, h, h / 2, Colors.withAlpha(Colors.darken(c, 0.6), 0.6));
        g.fillRoundRect(-w / 2, -h / 2, w, h, h / 2, fill);
        // weicher Glanz an der Oberkante
        g.fillRoundRect(-w / 2 + h * 0.3, -h / 2 + 1.5, w - h * 0.6, h * 0.18, h * 0.09, Colors.withAlpha(0xFFFFFF, 0.16));
        buttonLabel(g, b, 0x000000, 0x000000, fs);
    }

    /** Tempo: die Zahl hüpft beim Umschalten, ab 2x in Akzentfarbe. */
    private void paintSpeed(Gfx g, Button b) {
        double s = 1 + 0.08 * speedPop.value;
        g.scale(s, s);
        paintPlain(g, b);
    }

    /** Auto-Start: das Schleifen-Symbol dreht sich, solange die Wellen von selbst starten. */
    private void paintAuto(Gfx g, Button b) {
        double w = b.w;
        double h = b.h;
        double k = Math.max(b.hover.value * 0.6, b.press.value);
        double r = Math.min(h / 2, 16 * app.vp.u);
        if (b.selected) {
            g.fillRoundRect(-w / 2 + 3, -h / 2 + 3, w - 6, h - 6, r, Colors.withAlpha(b.color, 0.12 + 0.06 * k));
        } else if (k > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, r, Colors.withAlpha(0xFFFFFF, 0.08 * k));
        }
        g.save();
        g.rotate(b.selected ? time * 2.4 : 0);
        Icons.draw(g, Icon.LOOP, 0, 0, Math.min(Math.min(w, h) * 0.3, 11 * app.vp.u), b.selected ? b.color : Theme.TEXT, 0);
        g.restore();
    }

    /** Pause: im Hochformat ein runder, schwebender Knopf neben den Inseln. */
    private void paintPause(Gfx g, Button b) {
        if (lay.mode != GameLayout.Mode.COMPACT_PORT) {
            paintPlain(g, b);
            return;
        }
        double w = b.w;
        double h = b.h;
        double r = Math.min(w, h) / 2;
        Draw.glass(g, -w / 2, -h / 2, w, h, r, Math.max(b.hover.value * 0.5, b.press.value), app.vp.u);
        Icons.draw(g, Icon.PAUSE, 0, 0, r * 0.36, Theme.TEXT, 0);
    }

    /** Hochformat: die Turmleiste als schwebendes Dock aus Glas; sie gleitet weg, solange ein Turm gewählt ist. */
    private void drawDock(Gfx g, double u) {
        GameLayout.Rect t = lay.tray;
        double show = dockT.value;
        g.save();
        g.alpha(Mathx.clamp01(show * 1.4));
        if (placing != null && (dragging || pending)) {
            g.alpha(0.4);
        }
        g.translate(0, (1 - show) * (t.h + 24 * u));
        double top = t.y - 28 * u;
        double bot = Math.min(t.y + t.h, lay.mapY + lay.mapH);
        scrim(g, lay.mapX, top, lay.mapW, bot - top, 0, 0.5);
        Draw.glass(g, t.x, t.y, t.w, t.h, Math.min(t.h * 0.36, 22 * u), 0, u);
        for (Button c : cards) {
            c.render(g);
        }
        g.restore();
    }

    /** Hochformat: Tempo, Auto-Start und Leiste ein/aus teilen sich eine schwebende Kapsel neben der Start-Pille. */
    private void drawControlCapsule(Gfx g, double u) {
        if (!speedBtn.visible) {
            return;
        }
        double x0 = lay.speed.x;
        double x1 = lay.toggle.x + lay.toggle.w;
        Draw.glass(g, x0, lay.speed.y, x1 - x0, lay.speed.h, lay.speed.h / 2, 0, u);
        int hair = Colors.withAlpha(0xFFFFFF, 0.07);
        double hy = lay.speed.y + lay.speed.h * 0.28;
        double hh = lay.speed.h * 0.44;
        g.fillRect((lay.speed.x + lay.speed.w + lay.auto.x) / 2, hy, 1, hh, hair);
        g.fillRect((lay.auto.x + lay.auto.w + lay.toggle.x) / 2, hy, 1, hh, hair);
    }

    private void setOverlay(Overlay o) {
        if (overlay != o) {
            sheetT.snap(0);
            sheetT.target = 1;
        }
        overlay = o;
        overlayIn = 0;
        overlayUi.clear();
        cancelPlacing();
        if (o == Overlay.NONE) {
            return;
        }
        if (o == Overlay.SPECIAL) {
            buildSpecialButtons();
            return;
        }
        if (o == Overlay.PAUSE && arena == null) {
            trySaveRun();
        }
        if (arena != null) {
            buildArenaOverlay(o);
            return;
        }
        String back = editorReturn != null ? "Zurück zum Editor" : "Startseite";
        Runnable leave = () -> {
            if (editorReturn != null) {
                app.goTo(new EditorScene(app, editorReturn));
            } else {
                trySaveRun();
                app.goTo(new MenuScene(app));
            }
        };
        Runnable again = () -> {
            if (progressOn) {
                app.saves.endRun(level.id); // bewusst neu begonnen: der alte Lauf wird verworfen
            }
            app.goTo(new GameScene(app, level, editorReturn, startedEndless, null));
        };
        Button a;
        Button b;
        Button c = null;
        if (o == Overlay.PAUSE) {
            a = new Button("Weiter", Icon.PLAY, Theme.GREEN, () -> setOverlay(Overlay.NONE));
            b = new Button("Neu starten", Icon.LOOP, Theme.YELLOW, again);
            c = new Button(back, Icon.HOME, Theme.TEXT, leave);
        } else if (o == Overlay.WON) {
            a = new Button("Endlos weiter", Icon.WAVES, Theme.MAGENTA, this::continueEndless);
            b = new Button("Nochmal", Icon.LOOP, Theme.GREEN, again);
            c = new Button(back, Icon.HOME, Theme.TEXT, leave);
        } else {
            a = new Button("Nochmal", Icon.LOOP, Theme.YELLOW, again);
            b = new Button(back, Icon.HOME, Theme.TEXT, leave);
        }
        double delay = 0.25;
        LevelDef next = o == Overlay.WON ? nextLevel() : null;
        if (next != null) {
            // Nach einem Sieg gleich mit dem nächsten Level weitermachen (die wichtigste Schaltfläche steht oben).
            Button n = new Button("Nächstes Level", Icon.PLAY, Theme.CYAN, () -> startNext(next));
            n.style = Button.Style.PRIMARY;
            overlayUi.add(n).appearAfter(delay);
            delay += 0.08;
        } else {
            a.style = Button.Style.PRIMARY;
        }
        overlayUi.add(a).appearAfter(delay);
        overlayUi.add(b).appearAfter(delay + 0.08);
        if (c != null) {
            overlayUi.add(c).appearAfter(delay + 0.16);
        }
        styleSheetButtons();
        layoutOverlay();
    }

    /** Im Blatt: die erste Schaltfläche ist die Pille, alle weiteren sind schlichte Textaktionen. */
    private void styleSheetButtons() {
        for (int i = 0; i < overlayUi.buttons.size(); i++) {
            Button bt = overlayUi.buttons.get(i);
            bt.painter = i == 0 ? this::paintPill : this::paintPlain;
        }
    }

    /** Schaltflächen der Einblendungen in der Arena: Pause (Weiter, Neu starten, Lauf beenden) und Ergebnis. */
    private void buildArenaOverlay(Overlay o) {
        Runnable again = () -> {
            endArenaRun();
            app.saves.endRun(level.id);
            app.goTo(GameScene.arena(app, Arena.of(app.today()), null));
        };
        Button a;
        Button b;
        Button c;
        if (o == Overlay.PAUSE) {
            a = new Button("Weiter", Icon.PLAY, Theme.GREEN, () -> setOverlay(Overlay.NONE));
            b = new Button("Neu starten", Icon.LOOP, Theme.YELLOW, again);
            c = new Button("Lauf beenden und werten", Icon.FLAG, Theme.TEXT, () -> {
                setOverlay(Overlay.NONE);
                world.forceEnd(false);
            });
        } else {
            a = new Button("Nochmal", Icon.LOOP, Theme.ACCENT, again);
            b = new Button("Rangliste", Icon.BOARD, Theme.TEXT, () -> app.goTo(new ArenaScene(app)));
            c = new Button("Startseite", Icon.HOME, Theme.TEXT, () -> app.goTo(new MenuScene(app)));
        }
        a.style = Button.Style.PRIMARY;
        overlayUi.add(a).appearAfter(0.2);
        overlayUi.add(b).appearAfter(0.28);
        overlayUi.add(c).appearAfter(0.36);
        styleSheetButtons();
        layoutOverlay();
    }

    /** Wertet den Arena-Lauf (einmal): an die Bestenliste schicken, Rang abwarten. */
    private void endArenaRun() {
        if (arena == null || arenaSubmitted) {
            return;
        }
        arenaSubmitted = true;
        app.saves.endRun(level.id);
        arenaSaveOpen = false;
        if (world.clearedWaves() < 1) {
            arenaResult = new Leaderboard.ArenaResult(false, "leer", 0, 0, 0, false);
            return;
        }
        Leaderboard.ArenaRun run = new Leaderboard.ArenaRun(arena.id, world.score, world.clearedWaves(),
                (int) Math.floor(world.time), world.bestStreak, world.splitsText(), buildSummary());
        boolean pb = world.score > pbScore;
        app.board.submitArena(run, r -> {
            arenaResult = r;
            if (r.ok) {
                app.board.arenaList(arena.id, true, l -> {
                    if (l != null) {
                        arenaList = l;
                    }
                });
            }
        });
        if (pb) {
            newRecord = true;
        }
    }

    /** Kurzbeschreibung des Aufbaus für die Bestenliste ("PULS 4 · MÖRSER 2 · …"). */
    private String buildSummary() {
        StringBuilder sb = new StringBuilder();
        for (TowerType t : arena.def.pool) {
            int n = 0;
            for (Tower tw : world.towers) {
                if (tw.type == t) {
                    n++;
                }
            }
            if (n > 0) {
                if (sb.length() > 0) {
                    sb.append(" · ");
                }
                sb.append(t.label).append(' ').append(n);
            }
        }
        return sb.length() > 78 ? sb.substring(0, 78) : sb.toString();
    }

    /** Live-Platz aus der geladenen Rangliste; meldet Überholmanöver, wenn {@code announce}. */
    private void updateLiveRank(boolean announce) {
        if (arenaList == null || arena == null) {
            return;
        }
        long me = Math.max(world.score, 0);
        int rank = 1;
        int players = 1;
        Leaderboard.ArenaEntry passed = null;
        for (Leaderboard.ArenaEntry e : arenaList) {
            if (e.mine) {
                continue;
            }
            players++;
            if (e.score >= me) {
                rank++;
            } else if (passed == null || e.score > passed.score) {
                passed = e;
            }
        }
        if (announce && liveRank > 0 && rank < liveRank && passed != null && world.score > 0) {
            showToast("Platz " + rank + " – an " + passed.name + " vorbei!", Theme.STAR);
            scorePulse = 1;
        }
        liveRank = rank;
        livePlayers = players;
    }

    /** Der Lauf, mit dem verglichen wird: Platz 1 – oder, wenn man selbst vorn liegt, der Zweite. */
    private Leaderboard.ArenaEntry rival() {
        if (arenaList == null) {
            return null;
        }
        Leaderboard.ArenaEntry best = null;
        for (Leaderboard.ArenaEntry e : arenaList) {
            if (!e.mine && (best == null || e.score > best.score)) {
                best = e;
            }
        }
        return best;
    }

    /** Zwischenzeit nach einer Arena-Welle gegen den Rivalen und den eigenen Bestlauf. */
    private void showSplit() {
        int k = world.clearedWaves();
        long me = world.score;
        splitText = null;
        splitText2 = null;
        Leaderboard.ArenaEntry r = rival();
        if (r != null) {
            long other = r.splitAt(k);
            if (other < 0) {
                other = r.score; // der Rivale war hier schon am Ende
            }
            long d = me - other;
            splitText = (d >= 0 ? "+" : "−") + Fmt.compact(Math.abs(d)) + " vs " + r.name;
            splitColor = d >= 0 ? Theme.POS : Theme.NEG;
        }
        if (pbSplits.length > 0) {
            long other = k <= pbSplits.length ? pbSplits[k - 1] : pbScore;
            long d = me - other;
            String t = (d >= 0 ? "+" : "−") + Fmt.compact(Math.abs(d)) + " Bestwert";
            if (splitText == null) {
                splitText = t;
                splitColor = d >= 0 ? Theme.POS : Theme.NEG;
            } else {
                splitText2 = t;
                splitColor2 = d >= 0 ? Theme.POS : Theme.NEG;
            }
        }
        if (splitText != null) {
            splitTime = 3.6;
        }
    }

    /** Das Level, das nach diesem kommt, wenn es eingebaut und schon spielbar ist (sonst {@code null}). */
    private LevelDef nextLevel() {
        if (!progressOn) {
            return null;
        }
        int i = Levels.indexOf(level.id);
        List<LevelDef> all = Levels.builtins();
        if (i < 0 || i + 1 >= all.size()) {
            return null;
        }
        LevelDef n = all.get(i + 1);
        return progress.levelUnlocked(n.id) ? n : null;
    }

    /** Startet das nächste Level; ein dort gespeicherter Lauf wird fortgesetzt statt verworfen. */
    private void startNext(LevelDef n) {
        RunSave saved = app.saves.resumable(n.id);
        app.goTo(saved != null ? GameScene.resume(app, n, saved) : new GameScene(app, n));
    }

    /** Nach dem Sieg über die letzten festen Wellen weiterspielen: ab jetzt Endlosmodus mit Meisterstufen. */
    private void continueEndless() {
        world.enableEndless();
        ended = false;
        endDelay = 0;
        celebrate = 0;
        speedIndex = Math.min(speedIndex, speeds().length - 1);
        setOverlay(Overlay.NONE);
        showBanner("ENDLOS", "Meisterstufen freigeschaltet!", Theme.MAGENTA, 3.4);
        if (progressOn) {
            trySaveRun();
        }
    }

    private void select(Tower t) {
        Tower prev = selected;
        double oldX = lay.panel.x;
        double oldY = lay.panel.y;
        selected = t;
        sellArmed = 0;
        if (t != null) {
            cancelPlacing();
        }
        applyLayout();
        if (t == null || t == prev) {
            return;
        }
        if (prev == null) {
            // Auftritt: Das Popover wächst aus dem Turm, die Inhalte folgen nacheinander.
            popT.snap(0);
            popT.target = 1;
            popDX.snap(0);
            popDY.snap(0);
            rangeT.snap(0);
            rangeT.target = 1;
            Button[] order = {trackBtns[0], trackBtns[1], trackBtns[2], specialBtn, modeBtn, sellBtn};
            for (int i = 0; i < order.length; i++) {
                order[i].appearAfter(0.05 + 0.035 * i);
            }
        } else {
            // Wechsel: Das Popover gleitet zum neuen Turm, der Kreis blüht erneut auf.
            popDX.snap(oldX - lay.panel.x);
            popDY.snap(oldY - lay.panel.y);
            popDX.target = 0;
            popDY.target = 0;
            popT.kick(-1.4);
            rangeT.snap(0.5);
            rangeT.target = 1;
        }
    }

    private void cancelPlacing() {
        pending = false;
        placing = null;
        dragging = false;
        cardDown = false;
        ghostOnMap = false;
    }

    private void buyUpgrade(UpgradeTrack track) {
        if (selected == null) {
            return;
        }
        int cost = world.upgradeCost(selected, track);
        if (cost < 0) {
            return;
        }
        int i = track.ordinal();
        if (world.upgrade(selected, track)) {
            trackFlash[i] = 1;
            trackPop[i].kick(7);
        } else {
            trackShake[i] = 1;
            deny("Zu wenig Geld");
        }
    }

    private void sellSelected() {
        if (selected == null) {
            return;
        }
        if (sellArmed <= 0) {
            sellArmed = 2.2;
            return;
        }
        Tower t = selected;
        select(null);
        world.sell(t);
    }

    private void deny(String msg) {
        moneyDeny = 1;
        showToast(msg, Theme.RED);
    }

    private void showToast(String msg, int color) {
        if (toastTime <= 0) {
            toastT.snap(0);
        } else {
            toastT.kick(-2.5);
        }
        toastT.target = 1;
        toast = msg;
        toastColor = color;
        toastTime = 1.8;
    }

    private void showBanner(String title, String sub, int color, double seconds) {
        bannerTitle = title;
        bannerSub = sub;
        bannerColor = color;
        bannerTime = seconds;
        bannerTotal = seconds;
        introBanner = false;
    }

    // ------------------------------------------------------------------------------- Profil und Speichern

    /** Verbucht Abschüsse und Rekord im Profil und schreibt es weg. */
    private void commitStats() {
        if (!progressOn) {
            return;
        }
        int dk = world.kills - killsCommitted;
        if (dk > 0) {
            progress.addMetric(Metric.KILLS, dk);
            killsCommitted = world.kills;
        }
        if (arena != null) {
            announceAchievements();
            app.commitProgress();
            return;
        }
        int before = progress.best(level.id, world.endless);
        int medalBefore = progress.medal(level.id);
        int levelBefore = progress.level();
        progress.onRecord(level.id, world.clearedWaves(), world.endless);
        if (world.clearedWaves() > before && before > 0) {
            newRecord = true;
        }
        int medalNow = progress.medal(level.id);
        if (medalNow > medalBefore) {
            int xp = Medals.xpBetween(medalBefore, medalNow);
            progress.addXp(xp);
            xpRun += xp;
            int cr = progress.onMedals(medalBefore, medalNow);
            medalText = Medals.NAMES[medalNow - 1];
            showBanner(Medals.NAMES[medalNow - 1] + "-MEDAILLE!", "Welle " + Medals.WAVES[medalNow - 1] + " geschafft  ·  +" + xp
                    + " XP  ·  +" + cr + " Kristalle", Medals.COLORS[medalNow - 1], 3.6);
            fx.fireworkLater(0.0, world.width * 0.5, world.height * 0.4, Medals.COLORS[medalNow - 1], 2.2);
            fx.fireworkLater(0.25, world.width * 0.3, world.height * 0.3, Medals.COLORS[medalNow - 1], 1.8);
            fx.fireworkLater(0.5, world.width * 0.7, world.height * 0.3, Medals.COLORS[medalNow - 1], 1.8);
            if (progress.level() > levelBefore) {
                onLevelUp(levelBefore, progress.level());
            }
        }
        announceAchievements();
        app.commitProgress();
    }

    /** Prüft die Errungenschaften und zeigt neu erreichte Stufen als Banner. */
    private void announceAchievements() {
        if (!progressOn) {
            return;
        }
        List<String> got = progress.checkAchievements();
        if (!got.isEmpty()) {
            String first = got.get(0);
            int cut = first.indexOf(" · ");
            showBanner("ERRUNGENSCHAFT", got.size() > 1 ? got.size() + " neue Stufen!"
                    : (cut > 0 ? first.substring(0, cut) : first), Theme.YELLOW, 3.0);
        }
    }

    /** Speichert den Lauf, wenn der Zustand es erlaubt (alle Gegner der laufenden Wellen sind schon erschienen). */
    private void trySaveRun() {
        if (!progressOn || ended || world.state != World.State.RUNNING) {
            return;
        }
        if (arena != null && !suspending) {
            return; // Arena: kein Zwischenspeichern zum Zurückspulen – nur wenn die App in den Hintergrund geht
        }
        if (world.waveIndex == 0 && world.towers.isEmpty()) {
            return;
        }
        WorldSnapshot snap = world.snapshot();
        if (snap == null) {
            return;
        }
        commitStats();
        app.saves.saveRun(RunSave.of(level.id, app.saves.now(), snap));
        app.cloud.markDirty();
    }

    @Override
    public void onSuspend() {
        suspending = true;
        trySaveRun();
        suspending = false;
        if (arena != null && world.state == World.State.RUNNING && app.saves.resumable(level.id) != null) {
            arenaSaveOpen = true;
        }
        if (overlay == Overlay.NONE && world.state == World.State.RUNNING) {
            setOverlay(Overlay.PAUSE);
        }
    }

    @Override
    public void onExit() {
        if (progressOn && !ended) {
            commitStats();
        }
    }

    private void onLevelUp(int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int l = from + 1; l <= to; l++) {
            for (TowerType t : Progress.unlockedAt(l)) {
                if (sb.length() > 0) {
                    sb.append(" + ");
                }
                sb.append(t.label);
            }
        }
        String sub = sb.length() > 0 ? "Neu: " + sb : Progress.titleFor(to);
        showBanner("LEVEL " + to, sub, Theme.MAGENTA, 3.4);
        for (int i = 0; i < 4; i++) {
            fx.fireworkLater(0.18 * i, world.width * (0.25 + 0.17 * i), world.height * (0.3 + 0.1 * (i % 2)),
                    Colors.hsv(0.78 + 0.05 * i, 0.8, 1), 1.7);
        }
    }

    // ---------------------------------------------------------------------------------------- Update

    @Override
    public void update(double dt) {
        time += dt;
        ui.update(dt);
        overlayUi.update(dt);
        for (Button c : cards) {
            c.update(dt);
        }
        for (Button b : trackBtns) {
            b.update(dt);
        }
        sellBtn.update(dt);
        modeBtn.update(dt);
        specialBtn.update(dt);
        updateFloating(dt);
        if (overlay != Overlay.NONE) {
            overlayIn = Math.min(1, overlayIn + dt * 3);
        }
        railT.target = railWanted ? 1 : 0;
        railT.update(dt);
        if (Math.abs(railT.value - laidOutRail) > 0.002 || (selected != null) != laidOutSelected) {
            applyLayout();
        }

        fx.beginFrame();
        if (overlay == Overlay.NONE || overlay == Overlay.WON || overlay == Overlay.LOST) {
            boolean running = overlay == Overlay.NONE;
            if (running) {
                double[] sp = speeds();
                int steps = stepper.advance(dt * sp[Math.min(speedIndex, sp.length - 1)]);
                for (int i = 0; i < steps; i++) {
                    world.step();
                }
                if (arenaSaveOpen && steps > 0) {
                    // Es geht weiter: Der Stand vom Wegwischen darf nicht zum Zurückspulen taugen
                    app.saves.endRun(level.id);
                    app.cloud.markDirty();
                    arenaSaveOpen = false;
                }
                saveTimer += dt;
                if (saveTimer >= AUTOSAVE || saveSoon) {
                    saveTimer = 0;
                    saveSoon = false;
                    trySaveRun();
                }
            }
            for (int i = 0; i < world.projectiles.size(); i++) {
                listener.trail(world.projectiles.get(i), world.projectiles.get(i).x, world.projectiles.get(i).y);
            }
        }
        listener.update(dt);
        if (placing != null && ghostOnMap) {
            if (!shownInit) {
                shownX = ghostX;
                shownY = ghostY;
                shownInit = true;
            } else {
                shownX = Mathx.expDecay(shownX, ghostX, 34, dt);
                shownY = Mathx.expDecay(shownY, ghostY, 34, dt);
            }
        } else {
            shownInit = false;
        }

        if (world.state != World.State.RUNNING && overlay == Overlay.NONE) {
            endDelay += dt;
            if (endDelay > (world.state == World.State.WON ? 1.2 : 1.0)) {
                setOverlay(world.state == World.State.WON ? Overlay.WON : Overlay.LOST);
            }
        }
        if (world.state == World.State.WON) {
            celebrate -= dt;
            if (celebrate <= 0) {
                celebrate = 0.22;
                double wx = fx.particles.rng().range(120, world.width - 120);
                double wy = fx.particles.rng().range(80, world.height - 160);
                fx.firework(wx, wy, Colors.hsv(fx.particles.rng().nextDouble(), 0.85, 1), 1.6 + fx.particles.rng().nextDouble());
            }
        }

        // Anzeigen
        moneyShown.target = world.money;
        moneyShown.update(dt);
        if (arena != null) {
            scoreShown.target = world.score;
            scoreShown.update(dt);
            scorePulse = Math.max(0, scorePulse - dt * 2);
            splitTime = Math.max(0, splitTime - dt);
            rankCheck += dt;
            if (rankCheck > 0.5) {
                rankCheck = 0;
                updateLiveRank(true);
            }
        }
        livesPulse.target = 0;
        livesPulse.update(dt);
        moneyDeny = Math.max(0, moneyDeny - dt * 2.5);
        if (bannerTime > 0) {
            bannerTime -= dt;
        }
        if (toastTime > 0) {
            toastTime -= dt;
        }
        if (sellArmed > 0) {
            sellArmed -= dt;
        }
        if (selected != null && !world.towers.contains(selected)) {
            select(null);
        }
        startBtn.enabled = world.canStartWave() && overlay == Overlay.NONE;
        boolean early = world.wouldBeEarly();
        if (labelWave != world.waveIndex || labelEndless != world.endless || early != lastEarly) {
            labelWave = world.waveIndex;
            labelEndless = world.endless;
            lastEarly = early;
            String next = world.waveIndex == 0 ? "START" : (early ? "VORLAUF ×2" : "WELLE " + (world.waveIndex + 1));
            if (startBtn.label != null && !startBtn.label.equals(next)) {
                startPop.kick(6);
            }
            startBtn.label = next;
            if (speedIndex >= speeds().length) {
                speedIndex = 0;
            }
            speedBtn.label = (int) speeds()[speedIndex] + "x";
        }
        autoBtn.selected = world.autoStart;
        speedBtn.selected = speedIndex > 0;
    }

    /** Federn und kleine Reaktionen der schwebenden Oberfläche (unabhängig vom Spieltempo). */
    private void updateFloating(double dt) {
        popT.update(dt);
        popDX.update(dt);
        popDY.update(dt);
        rangeT.update(dt);
        dockT.target = selected != null ? 0 : 1;
        dockT.update(dt);
        startPop.update(dt);
        speedPop.update(dt);
        sheetT.update(dt);
        moneyPop.update(dt);
        heartPop.update(dt);
        GameLayout.Rect hr = lay.hud;
        boolean under = lay.mode == GameLayout.Mode.COMPACT_LAND && selected != null
                && lay.panel.x - lay.panelPad < hr.x + hr.w && lay.panel.x + lay.panel.w + lay.panelPad > hr.x;
        hudFade.target = under ? 0.18 : 1;
        hudFade.update(dt);
        boolean showConfirm = pending && placing != null && ghostOnMap && !mapPressed;
        if (showConfirm && !confirmShown) {
            confirmT.snap(0);
        }
        confirmShown = showConfirm;
        confirmT.target = showConfirm ? 1 : 0;
        confirmT.update(dt);
        if (toastTime <= 0.35) {
            toastT.target = 0;
        }
        toastT.update(dt);
        for (int i = 0; i < 3; i++) {
            trackPop[i].update(dt);
            trackFlash[i] = Math.max(0, trackFlash[i] - dt * 2.2);
            trackShake[i] = Math.max(0, trackShake[i] - dt * 2.6);
        }
        // Kacheln: heben sich beim Drücken und für den gewählten Turm; ein Turm, der gerade bezahlbar wird, ploppt auf.
        for (int i = 0; i < cards.length; i++) {
            TowerType type = cardType(i);
            Button c = cards[i];
            double want = Math.max(c.press.value > 0.05 ? 1 : 0, Math.max(placing == type && type != null ? 0.75 : 0,
                    c.hover.value * 0.55));
            cardLift[i].target = want;
            cardLift[i].update(dt);
            cardFlash[i] = Math.max(0, cardFlash[i] - dt * 1.8);
            boolean can = type != null && canBuild(type) && world.money >= world.buildCost(type);
            if (can && !cardCan[i] && time > 0.6) {
                cardFlash[i] = 1;
                cardLift[i].kick(6);
            }
            cardCan[i] = can;
        }
        // Geld: Zuwachs lässt die Zahl kurz hüpfen und grün aufleuchten
        double dm = world.money - lastMoney;
        if (dm >= 1) {
            moneyGain = Math.min(1, moneyGain + 0.35 + dm / 400.0);
            if (moneyPop.value < 0.25) {
                moneyPop.kick(Math.min(4, 1.2 + dm / 60.0));
            }
        }
        lastMoney = world.money;
        moneyGain = Math.max(0, moneyGain - dt * 2.2);
        // Wellenfortschritt: Anteil der schon besiegten Gegner der laufenden Wellen
        int left = world.enemiesRemaining();
        if (left <= 0) {
            waveMax = 0;
            waveProg.target = world.activeWaves() > 0 ? 0 : 1;
        } else {
            waveMax = Math.max(waveMax, left);
            waveProg.target = 1 - left / (double) waveMax;
        }
        waveProg.update(dt);
    }

    // ----------------------------------------------------------------------------------------- Zeichnen

    private void mapTransform(Gfx g) {
        if (lay.rotated) {
            g.translate(lay.mapX + lay.mapW, lay.mapY);
            g.rotate(Math.PI / 2);
        } else {
            g.translate(lay.mapX, lay.mapY);
        }
        g.scale(lay.mapScale, lay.mapScale);
    }

    @Override
    public void render(Gfx g) {
        Viewport vp = app.vp;
        double u = vp.u;
        g.fillRect(0, 0, vp.w, vp.h, Theme.BLACK);
        double alpha = stepper.alpha();
        double mapScale = lay.mapScale;

        // --- Karte ---
        Gfx wg = lay.rotated ? upright.wrap(g, -Math.PI / 2) : g;
        TowerArt.uprightAngle = lay.rotated ? -Math.PI / 2 : 0;
        g.save();
        double sx = fx.shake > 0 ? Math.sin(time * 91) * fx.shake : 0;
        double sy = fx.shake > 0 ? Math.cos(time * 77) * fx.shake : 0;
        mapTransform(g);
        g.clipRect(0, 0, world.width, world.height);
        g.translate(sx, sy);
        int accent = level.builtin && level.chapter >= 1 ? Worlds.accent(level.chapter) : Theme.CYAN;
        int lane = level.builtin && level.chapter >= 1 ? Worlds.lane(level.chapter) : neontd.render.PathArt.LANE;
        WorldView.drawBackground(g, world.width, world.height, level.builtin ? level.chapter : 0, accent, time);
        neontd.render.PathArt.drawZones(g, level.zones, accent, time);
        WorldView.drawPaths(g, world.paths, time, listener.baseFlash, lane);
        if (selected != null) {
            double bloom = Math.max(0, rangeT.value);
            WorldView.drawRange(g, selected.x, selected.y, selected.range * (0.55 + 0.45 * bloom), selected.type.color, time, true);
        } else if (hoverTower != null && !touchMode) {
            WorldView.drawRange(g, hoverTower.x, hoverTower.y, hoverTower.range, hoverTower.type.color, time, true);
        }
        WorldView.drawTowers(g, world, time);
        if (selected != null) {
            // Auswahlring: zieht sich beim Wählen von außen zusammen und atmet dann ruhig
            double pulse = 0.5 + 0.5 * Math.sin(time * 3.2);
            double in = Mathx.clamp01(rangeT.value);
            double rr = 44 + 2 * pulse + (1 - in) * 26;
            Neon.circle(g, selected.x, selected.y, rr, 1.6, Colors.withAlpha(0xFFFFFF, 0.25 + 0.45 * in), 4);
            g.beginPath();
            g.circle(selected.x, selected.y, rr + 7);
            g.strokeDashed(1.2, Colors.withAlpha(selected.type.color, 0.5 * in), 4, 10, time * 9);
        }
        // Auf kleinen Bildschirmen (Handy) die Gegner optisch vergrößern und die HP-Zahl lesbar halten.
        double enemyScale = Mathx.clamp(10.5 / (17 * mapScale), 1, 1.5);
        // Bei vielen Gegnern/Partikeln die Glühpässe sparen (Level of Detail), danach wiederherstellen.
        int savedQuality = Neon.quality;
        int crowd = world.enemies.size();
        double load = fx.load();
        if (crowd > 90 || load > 0.8) {
            Neon.quality = 0;
        } else if (crowd > 45 || load > 0.5) {
            Neon.quality = Math.min(Neon.quality, 1);
        }
        WorldView.drawEnemies(wg, world, alpha, time, enemyScale, 9.5 / mapScale);
        WorldView.drawProjectiles(g, world, alpha);
        WorldView.drawEffects(wg, fx);
        Neon.quality = savedQuality;
        drawGhost(g);
        g.restore();
        TowerArt.uprightAngle = 0;

        // Wellen-Banner und Zwischenzeit über der Karte
        drawBanner(g);
        drawSplit(g, u);
        if (confirmT.value > 0.01 && placing != null && ghostOnMap) {
            drawConfirm(g);
        }

        // --- HUD, Dock, Steuerung, Popover: alles schwebt über dem Spielfeld ---
        drawHud(g, u);
        double open = lay.compact() ? railT.value : 1;
        boolean portraitDock = lay.mode == GameLayout.Mode.COMPACT_PORT;
        if (tilesVisible() || (portraitDock && lay.showTiles && dockT.value > 0.02)) {
            g.save();
            if (lay.compact()) {
                g.alpha(Mathx.clamp01(open * 1.4));
            }
            if (portraitDock) {
                drawDock(g, u);
            } else {
                for (Button c : cards) {
                    c.render(g);
                }
            }
            g.restore();
        }
        if (selected == null && lay.mode == GameLayout.Mode.STACKED) {
            drawInfoPanel(g, u);
        }
        if (portraitDock) {
            drawControlCapsule(g, u);
        }
        ui.render(g);
        if (selected != null) {
            drawUpgradePanel(g, u);
        }
        drawToast(g, u);

        if (overlay != Overlay.NONE) {
            drawOverlay(g, u);
        }
    }

    /**
     * Wie weit (in UI-Einheiten) der Turm beim ersten Ziehen über dem Finger schwebt, damit der Finger ihn nicht verdeckt.
     * Danach wird er relativ verschoben (wie ein Trackpad): Der Finger kann irgendwo liegen und den Turm feinfühlig führen.
     */
    public static final double TOUCH_LIFT = 34;

    private static final double CONFIRM_DX = 62;

    /** Mittelpunkt und Radius der Bestätigungsknöpfe (Bildschirm): {haken x, y, abbruch x, y, radius}. */
    private double[] confirmButtons() {
        double k = Math.max(app.vp.u, 1.05);
        double r = 24 * k;
        double sx = lay.screenX(ghostX, ghostY, world.height);
        double sy = lay.screenY(ghostX, ghostY);
        double dx = CONFIRM_DX * k;
        double minX = lay.mapX + r;
        double maxX = lay.mapX + lay.mapW - r;
        double okX = Mathx.clamp(sx + dx, minX, maxX);
        double noX = Mathx.clamp(sx - dx, minX, maxX);
        if (okX - noX < r * 2.2) {
            okX = Math.min(maxX, noX + r * 2.2);
        }
        double y = Mathx.clamp(sy, lay.mapY + r, lay.mapY + lay.mapH - r);
        return new double[] {okX, y, noX, y, r};
    }

    private void drawConfirm(Gfx g) {
        double[] c = confirmButtons();
        double r = c[4];
        double t = Math.max(0, confirmT.value);
        double sx = lay.screenX(shownInit ? shownX : ghostX, shownInit ? shownY : ghostY, world.height);
        double sy = lay.screenY(shownInit ? shownX : ghostX, shownInit ? shownY : ghostY);
        double spread = Mathx.clamp01(t);
        double okX = sx + (c[0] - sx) * spread;
        double noX = sx + (c[2] - sx) * spread;
        double y = sy + (c[1] - sy) * spread;
        double breathe = ghostValid ? 1 + 0.045 * Math.sin(time * 4.2) : 1;
        double ro = r * t * breathe;
        double rn = r * t;
        g.save();
        g.alpha(Mathx.clamp01(t * 1.6));
        int ok = ghostValid ? Theme.GREEN : Colors.withAlpha(Theme.GREEN, 0.3);
        if (ghostValid) {
            g.radialGlow(okX, y, ro * 1.9, Colors.withAlpha(Theme.GREEN, 0.18));
        }
        g.fillCircle(okX, y + 3 * app.vp.u, ro * 1.08, Colors.withAlpha(0x000000, 0.35));
        g.fillCircle(okX, y, ro, Colors.withAlpha(0x0B0B10, 0.9));
        Neon.circle(g, okX, y, ro, 2.2, ok, ghostValid ? 7 : 0);
        Icons.draw(g, Icon.CHECK, okX, y, ro * 0.5, ok, ghostValid ? 4 : 0);
        g.fillCircle(noX, y + 3 * app.vp.u, rn * 1.08, Colors.withAlpha(0x000000, 0.35));
        g.fillCircle(noX, y, rn, Colors.withAlpha(0x0B0B10, 0.9));
        Neon.circle(g, noX, y, rn, 2.2, Theme.RED, 7);
        Icons.draw(g, Icon.CROSS, noX, y, rn * 0.45, Theme.RED, 4);
        g.restore();
    }

    private void drawGhost(Gfx g) {
        if (placing == null || !ghostOnMap) {
            return;
        }
        double pulse = 0.5 + 0.5 * Math.sin(time * 6);
        double gx = shownInit ? shownX : ghostX;
        double gy = shownInit ? shownY : ghostY;
        WorldView.drawRange(g, gx, gy, placing.range, placing.color, time, ghostValid);
        g.save();
        g.alpha(ghostValid ? 0.85 : 0.55);
        int tint = ghostValid ? placing.color : Theme.RED;
        double bob = pending ? Math.sin(time * 4) * 1.6 : 0;
        TowerArt.drawIcon(g, placing, gx, gy + bob, World.TOWER_RADIUS * (pending ? 1.06 : 1), time);
        g.restore();
        if (!ghostValid) {
            Neon.circle(g, gx, gy, World.TOWER_RADIUS + 3 + pulse * 2, 2.2, tint, 6);
            Icons.draw(g, Icon.CROSS, gx, gy, 11, Theme.RED, 3);
        }
    }

    private void drawBanner(Gfx g) {
        if (bannerTime <= 0 || bannerTitle == null) {
            return;
        }
        double u = app.vp.u;
        double total = bannerTotal;
        double t = Math.min(total, bannerTime);
        double inT = Mathx.clamp01((total - t) / 0.28);
        double outT = Mathx.clamp01(t / 0.4);
        double a = Math.min(inT, outT);
        double sc = 0.94 + 0.06 * Easing.outBack(inT);
        double mw = lay.mapW;
        double cx = lay.mapX + mw / 2;
        String title = bannerTitle.charAt(0) + bannerTitle.substring(1).toLowerCase();
        boolean hasSub = bannerSub != null && !bannerSub.isEmpty();
        double cy = lay.rotated ? lay.clearTop + 56 * u + (hasSub ? 24 : 16) * u
                : lay.mapY + Math.min(lay.mapH * 0.2, 76 * u);
        double ts = Math.min(Kit.T_TITLE * u, mw * 0.085);
        double ss = Math.max(11, Kit.T_BODY * u);
        double w = Math.min(Math.max(g.textWidth(title, ts, true), hasSub ? g.textWidth(bannerSub, ss, false) : 0) + 60 * u,
                mw - 8 * u);
        g.save();
        g.alpha(a);
        g.translate(cx, cy);
        g.scale(sc, sc);
        g.translate(0, (1 - Easing.outCubic(inT)) * -10 * u);
        // weicher dunkler Schleier statt Kasten, darüber ein Hauch der Bannerfarbe
        g.save();
        g.scale(1, hasSub ? 0.42 : 0.3);
        g.radialGlow(0, 0, w * 0.62, Colors.withAlpha(0x000000, 0.88));
        g.radialGlow(0, 0, w * 0.5, Colors.withAlpha(bannerColor, 0.10));
        g.restore();
        Draw.fit(g, title, 0, hasSub ? -ts * 0.38 : 0, ts, mw - 24 * u, Colors.lighten(bannerColor, 0.4), Gfx.ALIGN_CENTER, true);
        if (hasSub) {
            Draw.fit(g, bannerSub, 0, ts * 0.58, ss, mw - 32 * u, Colors.withAlpha(0xFFFFFF, 0.82), Gfx.ALIGN_CENTER, false);
        }
        g.restore();
    }

    private void drawToast(Gfx g, double u) {
        if (toastTime <= 0 || toast == null) {
            return;
        }
        double t = toastT.value;
        double a = Math.min(Mathx.clamp01(toastTime / 0.35), Mathx.clamp01(t * 1.8));
        double fs = Math.max(12, 14 * u);
        double h = 36 * u;
        double w = Math.min(lay.mapW - 8 * u, g.textWidth(toast, fs, true) + 32 * u + h * 0.5);
        double cx = lay.mapX + lay.mapW / 2;
        double y = lay.clearBottom - h - 12 * u + (1 - t) * 22 * u;
        double sc = 0.9 + 0.1 * t;
        g.save();
        g.alpha(a);
        g.translate(cx, y + h / 2);
        g.scale(sc, sc);
        Draw.glass(g, -w / 2, -h / 2, w, h, h / 2, 0, u);
        double dot = h * 0.12 * (1 + 0.25 * Math.max(0, Math.sin(time * 6)));
        g.radialGlow(-w / 2 + h * 0.5, 0, h * 0.42, Colors.withAlpha(toastColor, 0.35));
        g.fillCircle(-w / 2 + h * 0.5, 0, dot, toastColor);
        double shrink = Math.min(1, (w - 28 * u - h * 0.5) / Math.max(1, g.textWidth(toast, fs, true)));
        g.text(toast, h * 0.25, 0, fs * shrink, Theme.TEXT, Gfx.ALIGN_CENTER, true);
        g.restore();
    }

    // ------------------------------------------------------------------------------------------- HUD

    private String waveText(boolean shortForm) {
        if (world.endless) {
            return (shortForm ? "W " : "WELLE ") + world.waveIndex + " ∞";
        }
        return (shortForm ? "W " : "WELLE ") + Math.min(world.waveIndex, world.totalWaves()) + "/" + world.totalWaves();
    }

    private void drawHud(Gfx g, double u) {
        String lives = Integer.toString(world.lives);
        String money = Fmt.tight(moneyShown.value);
        GameLayout.Rect h = lay.hud;
        switch (lay.mode) {
            case DOCKED: {
                double rowH = 34 * u;
                hudLine(g, h.x, h.y + rowH / 2, h.w, 17 * u, u, false);
                double y2 = h.y + rowH + 6 * u;
                g.fillRect(h.x, y2, h.w, 1, Colors.withAlpha(0xFFFFFF, 0.08));
                String wv = waveText(false);
                wv = wv.charAt(0) + wv.substring(1, 5).toLowerCase() + wv.substring(5);
                g.text(wv, h.x, y2 + rowH / 2 + 2 * u, Kit.T_BODY * u, Theme.TEXT, Gfx.ALIGN_LEFT, true);
                g.text(world.enemiesRemaining() + " Gegner", h.x + h.w, y2 + rowH / 2 + 2 * u, Kit.T_CAPTION * u,
                        Theme.MUTED, Gfx.ALIGN_RIGHT, false);
                if (arena != null) {
                    drawScoreBar(g, h.x, y2 + rowH + 6 * u, h.w, rowH * 1.3, u);
                } else {
                    drawLevelBar(g, h.x, y2 + rowH + 6 * u, h.w, rowH, u);
                }
                break;
            }
            case STACKED:
            case COMPACT_PORT:
                drawIslands(g, h.x, h.y, h.w, h.h, u, false);
                break;
            default: {
                // Handy quer: zwei kleine Inseln schweben oben links auf der Karte; liegt das Popover darüber, treten
                // sie zurück, damit nichts durchscheint
                g.save();
                g.alpha(hudFade.value);
                drawIslands(g, h.x, h.y, h.w, h.h, u, true);
                g.restore();
                break;
            }
        }
    }

    // ------------------------------------------------------------------------------------ HUD-Inseln

    /** Breite (und auf Wunsch Zeichnung) eines Wertes einer Insel: Symbol mit optionalem Fortschrittsring, dann Zahl. */
    private double islandValue(Gfx g, double x, double cy, Icon icon, int iconColor, String value, int textColor,
                               double fs, double pop, double ring, int ringColor, double u, boolean draw) {
        double is = fs * 0.42;
        double lead = ring >= 0 ? is * 0.5 : 0;
        double w = lead + is * 2 + 6 * u + g.textWidth(value, fs, true);
        if (!draw) {
            return w;
        }
        double ix = x + lead + is;
        double sc = 1 + 0.14 * pop;
        g.save();
        g.translate(ix, cy);
        g.scale(sc, sc);
        if (ring >= 0) {
            double rr = is * 1.52;
            g.strokeCircle(0, 0, rr, 1.5 * u, Colors.withAlpha(0xFFFFFF, 0.12));
            if (ring > 0.001) {
                g.beginPath();
                g.arc(0, 0, rr, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * Mathx.clamp01(ring));
                g.stroke(1.7 * u, ringColor);
            }
            Icons.draw(g, icon, 0, 0, is * 0.8, iconColor, 0);
        } else {
            Icons.draw(g, icon, 0, 0, is, iconColor, 0);
        }
        g.restore();
        g.text(value, x + lead + is * 2 + 6 * u + (ring >= 0 ? is * 0.15 : 0), cy, fs * (1 + 0.05 * pop), textColor,
                Gfx.ALIGN_LEFT, true);
        return w;
    }

    /**
     * Kopfzeile als zwei schwebende Glas-Inseln: links Leben, Geld und Spielerlevel (Arena: Punkte mit Multiplikator),
     * rechts die Welle mit einem Ring, der sich mit den besiegten Gegnern füllt. Werte hüpfen bei Änderungen.
     * {@code packed}: die Wellen-Insel folgt direkt auf die linke (Handy quer, damit die Kartenmitte frei bleibt).
     */
    private void drawIslands(Gfx g, double x, double y, double w, double h, double u, boolean packed) {
        String lives = Integer.toString(world.lives);
        String money = Fmt.tight(moneyShown.value);
        String third;
        if (arena != null) {
            third = Fmt.tight(scoreShown.value);
        } else {
            third = Integer.toString(progress.level());
        }
        String wave;
        if (arena != null) {
            wave = "W" + world.waveIndex + (liveRank > 0 ? "  #" + liveRank : "");
        } else if (world.endless) {
            wave = "Welle " + world.waveIndex;
        } else {
            wave = "Welle " + Math.min(world.waveIndex, world.totalWaves()) + "/" + world.totalWaves();
        }
        String waveShort = arena != null ? wave : (world.endless ? Integer.toString(world.waveIndex)
                : Math.min(world.waveIndex, world.totalWaves()) + "/" + world.totalWaves());
        double fs = Math.min(h * 0.5, 17 * u);
        double padX = h * 0.4;
        double gap = fs * 0.85;
        double islandGap = 8 * u;
        double levelRing = arena != null ? Math.min(1, world.streak / (double) World.STREAK_MAX)
                : (progressOn ? progress.levelFraction() : 0);
        String mult = arena != null ? "×" + Fmt.one(world.multiplier()) : null;
        double leftW = 0;
        double rightW = 0;
        String waveText = wave;
        for (int pass = 0; pass < 3; pass++) {
            double multW = mult != null ? g.textWidth(mult, fs * 0.78, true) + 5 * u : 0;
            leftW = padX * 2 + islandValue(g, 0, 0, Icon.HEART, 0, lives, 0, fs, 0, -1, 0, u, false) + gap
                    + islandValue(g, 0, 0, Icon.GEM, 0, money, 0, fs, 0, -1, 0, u, false) + gap
                    + (arena != null ? g.textWidth(third, fs, true) + multW
                    : islandValue(g, 0, 0, Icon.STAR, 0, third, 0, fs, 0, levelRing, 0, u, false));
            rightW = padX * 2 + islandValue(g, 0, 0, Icon.WAVES, 0, waveText, 0, fs, 0, 0, 0, u, false);
            if (leftW + rightW + islandGap <= w) {
                break;
            }
            if (pass == 0) {
                waveText = waveShort;
            } else {
                double k = (w - islandGap) / (leftW + rightW);
                fs *= k;
                padX *= Math.max(0.7, k);
                gap *= k;
            }
        }
        double cy = y + h / 2;
        double r = h / 2;
        // linke Insel
        Draw.glass(g, x, y, leftW, h, r, 0, u);
        double xx = x + padX;
        double lp = Math.max(livesPulse.value, 0);
        int lc = Colors.lerp(Theme.TEXT, Theme.RED, lp);
        xx += islandValue(g, xx, cy, Icon.HEART, Theme.LIFE, lives, lc, fs, heartPop.value, -1, 0, u, true) + gap;
        double shake = moneyDeny > 0.05 ? Math.sin(time * 62) * moneyDeny * 3 * u : 0;
        int mc = moneyDeny > 0.05 ? Colors.lerp(Theme.TEXT, Theme.RED, Math.min(1, moneyDeny))
                : Colors.lerp(Theme.TEXT, Colors.lighten(Theme.MONEY, 0.35), Math.min(1, moneyGain) * 0.75);
        xx += islandValue(g, xx + shake, cy, Icon.GEM, Theme.MONEY, money, mc, fs, moneyPop.value, -1, 0, u, true) + gap;
        if (arena != null) {
            double pop = 1 + 0.08 * scorePulse;
            g.text(third, xx, cy, fs * pop, Theme.STAR, Gfx.ALIGN_LEFT, true);
            xx += g.textWidth(third, fs * pop, true) + 5 * u;
            g.text(mult, xx, cy + fs * 0.06, fs * 0.78, multColor(), Gfx.ALIGN_LEFT, true);
        } else {
            islandValue(g, xx, cy, Icon.STAR, Theme.MAGENTA, third, Theme.TEXT, fs, 0, levelRing, Theme.MAGENTA, u, true);
        }
        // rechte Insel: Welle mit Fortschrittsring
        double rx = packed ? x + leftW + islandGap : x + w - rightW;
        Draw.glass(g, rx, y, rightW, h, r, 0, u);
        boolean running = world.activeWaves() > 0;
        int wc = arena != null && liveRank == 1 ? Theme.STAR : Theme.TEXT;
        int ringC = running ? Theme.ACCENT : Colors.withAlpha(Theme.GREEN, 0.9);
        double ring = running ? waveProg.value : (world.waveIndex > 0 ? 1 : 0);
        islandValue(g, rx + padX, cy, Icon.WAVES, running ? Theme.ACCENT : Theme.MUTED, waveText, wc, fs, 0, ring, ringC, u, true);
    }

    /**
     * Eine Zeile mit Leben, Geld, Spielerlevel (bzw. Punkte in der Arena) links und der Welle rechts – Symbol und Wert,
     * keine Flächen.
     */
    private void hudLine(Gfx g, double x, double cy, double w, double fs, double u) {
        hudLine(g, x, cy, w, fs, u, true);
    }

    private void hudLine(Gfx g, double x, double cy, double w, double fs, double u, boolean showWave) {
        String lives = Integer.toString(world.lives);
        String money = Fmt.tight(moneyShown.value);
        double gap = fs * 1.15;
        double xx = x;
        int lc = Colors.lerp(Theme.TEXT, Theme.RED, livesPulse.value);
        xx += Kit.iconValue(g, xx, cy, Icon.HEART, lives, Theme.LIFE, lc, fs * (1 + 0.12 * livesPulse.value), u) + gap;
        int mc = moneyDeny > 0.05 ? Colors.lerp(Theme.TEXT, Theme.RED, Math.min(1, moneyDeny)) : Theme.TEXT;
        xx += Kit.iconValue(g, xx, cy, Icon.GEM, money, Theme.MONEY, mc, fs, u) + gap;
        String wave;
        int wc = Theme.TEXT;
        if (arena != null) {
            double pop = 1 + 0.08 * scorePulse;
            String sc = Fmt.tight(scoreShown.value);
            g.text(sc, xx, cy, fs * pop, Theme.STAR, Gfx.ALIGN_LEFT, true);
            xx += g.textWidth(sc, fs * pop, true) + 6 * u;
            g.text("×" + Fmt.one(world.multiplier()), xx, cy + fs * 0.06, fs * 0.78, multColor(), Gfx.ALIGN_LEFT, true);
            wave = "W" + world.waveIndex + (liveRank > 0 ? "  #" + liveRank : "");
            wc = liveRank == 1 ? Theme.STAR : Theme.TEXT;
        } else {
            xx += Kit.iconValue(g, xx, cy, Icon.STAR, Integer.toString(progress.level()), Theme.MAGENTA, Theme.TEXT, fs, u);
            if (world.endless) {
                wave = "Welle " + world.waveIndex;
            } else {
                wave = "Welle " + Math.min(world.waveIndex, world.totalWaves()) + "/" + world.totalWaves();
            }
        }
        double room = x + w - xx - 12 * u;
        double ws = Math.min(fs, room / Math.max(1, g.textWidth(wave, fs, true)) * fs);
        if (showWave && ws > fs * 0.6) {
            g.text(wave, x + w, cy, ws, wc, Gfx.ALIGN_RIGHT, true);
        }
    }

    /** Farbe des Multiplikators: grau bei ×1, dann über Cyan zu Gold bei der vollen Serie. */
    private int multColor() {
        if (world.streak <= 0) {
            return Theme.MUTED;
        }
        double f = Math.min(1, world.streak / (double) World.STREAK_MAX);
        return Colors.lerp(Theme.ACCENT, Theme.STAR, f);
    }

    /** Arena auf dem PC: Punkte, Multiplikator, Serie und Live-Platz in der Seitenleiste. */
    private void drawScoreBar(Gfx g, double x, double y, double w, double h, double u) {
        double pad = 0;
        g.text(Fmt.points((long) scoreShown.value), x + pad, y + h * 0.36, h * 0.34 * (1 + 0.06 * scorePulse), Theme.TEXT,
                Gfx.ALIGN_LEFT, true);
        String m = "×" + Fmt.one(world.multiplier());
        g.text(m, x + w - pad, y + h * 0.36, h * 0.28, multColor(), Gfx.ALIGN_RIGHT, true);
        String rk = liveRank > 0 ? "Platz " + liveRank + " von " + livePlayers : "Arena " + arena.label();
        g.text(rk + "  ·  Serie " + world.streak, x + pad, y + h * 0.72, h * 0.2, Theme.MUTED, Gfx.ALIGN_LEFT, false);
        double f = Math.min(1, world.streak / (double) World.STREAK_MAX);
        Draw.bar(g, x + w - pad - w * 0.3, y + h * 0.72 - 2, w * 0.3, 4, f, Theme.STAR);
    }

    /** Zwischenzeit nach einer Arena-Welle, als Pille oben auf der Karte. */
    private void drawSplit(Gfx g, double u) {
        if (splitTime <= 0 || splitText == null) {
            return;
        }
        double a = Math.min(Mathx.clamp01(splitTime / 0.4), Mathx.clamp01((3.6 - splitTime) / 0.2));
        double fs = Math.max(11, 13 * u);
        double gap = 14 * u;
        double w1 = g.textWidth(splitText, fs, true);
        double w2 = splitText2 == null ? 0 : g.textWidth(splitText2, fs, true) + gap;
        double h = 30 * u;
        double w = w1 + w2 + 28 * u;
        double cx = lay.mapX + lay.mapW / 2;
        double y = lay.clearTop + 8 * u;
        g.save();
        g.alpha(a);
        g.fillRoundRect(cx - w / 2, y, w, h, h / 2, Colors.withAlpha(Theme.SURFACE2, 0.96));
        double tx = cx - w / 2 + 14 * u;
        g.text(splitText, tx, y + h / 2, fs, splitColor, Gfx.ALIGN_LEFT, true);
        if (splitText2 != null) {
            g.fillCircle(tx + w1 + gap / 2, y + h / 2, 1.6 * u, Theme.MUTED);
            g.text(splitText2, tx + w1 + gap, y + h / 2, fs, splitColor2, Gfx.ALIGN_LEFT, true);
        }
        g.restore();
    }

    /** Dritte Zeile der Seitenleiste: Spielerlevel mit Titel und Fortschrittsbalken. */
    private void drawLevelBar(Gfx g, double x, double y, double w, double h, double u) {
        g.text("Level " + progress.level(), x, y + h * 0.38, Kit.T_BODY * u, Theme.TEXT, Gfx.ALIGN_LEFT, true);
        g.text(progress.title(), x + w, y + h * 0.38, Kit.T_CAPTION * u, Theme.MUTED, Gfx.ALIGN_RIGHT, false);
        Kit.meter(g, x, y + h * 0.78, w, progressOn ? progress.levelFraction() : 0, Theme.MAGENTA, u);
    }

    // ---------------------------------------------------------------------------------- Shop & Panel

    private void paintCard(Gfx g, Button b, TowerType type, int index) {
        double w = b.w;
        double h = b.h;
        boolean unlocked = canBuild(type);
        boolean can = unlocked && world.money >= world.buildCost(type);
        // hebt sich dem Finger entgegen (Feder) – der gewählte Turm schwebt etwas höher
        double lift = cardLift[index].value;
        g.translate(0, -lift * 4.5 * app.vp.u);
        g.scale(1 + 0.07 * lift, 1 + 0.07 * lift);
        boolean active = placing == type;
        double hv = Math.max(b.hover.value, active ? 1 : 0);
        int c = type.color;
        double r = Math.min(w, h) * 0.26;
        boolean horizontal = w > h * 1.5;
        // keine Kachel: nur beim Drücken/Hover eine weiche Aufhellung, der gewählte Turm leuchtet in seiner Farbe
        double press = Math.max(b.hover.value * 0.6, b.press.value);
        if (active) {
            if (horizontal) {
                g.fillRoundRect(-w / 2, -h / 2, w, h, r, Colors.withAlpha(c, 0.14));
            } else {
                g.radialGlow(0, -h * 0.14, Math.min(w, h) * 0.55, Colors.withAlpha(c, 0.35));
            }
        } else if (press > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, r, Colors.withAlpha(0xFFFFFF, 0.07 * press));
        }
        g.save();
        g.alpha(!unlocked ? 0.38 : (can ? 1 : 0.55));
        String cost = Fmt.compact(world.buildCost(type));
        if (horizontal) {
            double ir = h * 0.3;
            TowerArt.drawIcon(g, type, -w / 2 + h * 0.52, 0, ir, app.time);
            double tx = -w / 2 + h * 1.02;
            g.text(type.label, tx, -h * 0.17, Math.max(11, h * 0.26), Theme.TEXT, Gfx.ALIGN_LEFT, true);
            if (unlocked) {
                Icons.draw(g, Icon.GEM, tx + h * 0.1, h * 0.2, h * 0.12, Theme.MONEY, 0);
                g.text(cost, tx + h * 0.28, h * 0.2, Math.max(11, h * 0.25), can ? Theme.MONEY : Theme.RED,
                        Gfx.ALIGN_LEFT, true);
            }
        } else {
            double ir = Math.min(w * 0.36, h * 0.29);
            TowerArt.drawIcon(g, type, 0, -h * 0.14, ir, app.time);
            if (active) {
                g.fillRoundRect(-w * 0.18, h * 0.47, w * 0.36, 2.5 * app.vp.u, 1.2 * app.vp.u, c);
            }
            if (unlocked && !can) {
                // Spar-Ring: füllt sich, während das Geld auf den Preis zuwächst
                double f = Mathx.clamp01(world.money / Math.max(1.0, world.buildCost(type)));
                double rr = ir * 1.22;
                g.strokeCircle(0, -h * 0.14, rr, 1.6 * app.vp.u, Colors.withAlpha(0xFFFFFF, 0.08));
                if (f > 0.01) {
                    g.beginPath();
                    g.arc(0, -h * 0.14, rr, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * f);
                    g.stroke(1.8 * app.vp.u, Colors.withAlpha(Theme.MONEY, 0.85));
                }
            }
            if (unlocked) {
                double cs = Math.max(9, Math.min(w * 0.23, h * 0.2));
                double tw = g.textWidth(cost, cs, true);
                double gem = Math.min(w * 0.08, h * 0.08);
                double x0 = -(tw + gem * 2.4) / 2;
                Icons.draw(g, Icon.GEM, x0 + gem, h * 0.31, gem, Theme.MONEY, 0);
                g.text(cost, x0 + gem * 2.4, h * 0.31, cs, can ? Theme.MONEY : Theme.RED, Gfx.ALIGN_LEFT, true);
            }
        }
        g.restore();
        if (!unlocked) {
            double ls = Math.min(w, h) * 0.18;
            double lx = horizontal ? w / 2 - h * 0.62 : 0;
            double ly = horizontal ? 0 : -h * 0.12;
            Icons.draw(g, Icon.LOCK, lx, ly, ls, Theme.MUTED, 0);
            String need = "LV " + type.unlockLevel;
            if (horizontal) {
                g.text(need, -w / 2 + h * 1.02, h * 0.2, Math.max(10, h * 0.24), Theme.MUTED, Gfx.ALIGN_LEFT, true);
            } else {
                g.text(need, 0, h * 0.31, Math.max(9, Math.min(w * 0.24, h * 0.2)), Theme.MUTED, Gfx.ALIGN_CENTER, true);
            }
        }
        if (!app.platform.touchPrimary() && horizontal) {
            g.text(Integer.toString(index + 1), -w / 2 + 8, -h / 2 + 10, 10, Theme.MUTED, Gfx.ALIGN_LEFT, true);
        }
        if (cardFlash[index] > 0.01) {
            // gerade bezahlbar geworden: ein Lichtring breitet sich aus
            double f = cardFlash[index];
            double cy = horizontal ? 0 : -h * 0.14;
            double cx = horizontal ? -w / 2 + h * 0.52 : 0;
            double base = horizontal ? h * 0.3 : Math.min(w * 0.36, h * 0.29);
            g.strokeCircle(cx, cy, base * (1.1 + 0.9 * (1 - f)), 2 * app.vp.u * f, Colors.withAlpha(c, 0.8 * f));
        }
    }

    private void paintStartTile(Gfx g, Button b) {
        double w = b.w;
        double h = b.h;
        int c = Theme.GREEN;
        double r = Math.min(w, h) * 0.32;
        double hv = Math.max(b.hover.value, 0);
        g.fillRoundRect(-w / 2, -h / 2, w, h, r, Colors.lerp(Colors.lighten(c, 0.08 * hv), Colors.darken(c, 0.2), b.press.value));
        Icons.draw(g, Icon.PLAY, 0, -h * 0.14, Math.min(w * 0.28, h * 0.22), 0x000000, 0);
        String t = world.waveIndex == 0 ? "START" : "W" + (world.waveIndex + 1);
        g.text(t, 0, h * 0.32, Math.max(9, Math.min(w * 0.24, h * 0.17)), 0x000000, Gfx.ALIGN_CENTER, true);
    }

    private void paintToggle(Gfx g, Button b) {
        double w = b.w;
        double h = b.h;
        double hv = b.hover.value;
        double r = Math.min(h / 2, 16 * app.vp.u);
        double k = Math.max(hv * 0.6, b.press.value);
        if (k > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, r, Colors.withAlpha(0xFFFFFF, 0.08 * k));
        }
        double ang;
        if (lay.mode == GameLayout.Mode.COMPACT_PORT) {
            ang = railWanted ? Math.PI : 0;
        } else {
            ang = railWanted ? Math.PI / 2 : -Math.PI / 2;
        }
        g.save();
        g.rotate(ang);
        Icons.draw(g, Icon.UP, 0, 0, Math.min(w, h) * 0.24, Theme.TEXT, 0);
        g.restore();
    }

    /**
     * Auf dem Handy wächst das Popover aus dem Turm heraus (Feder mit leichtem Überschwingen) und gleitet beim
     * Turmwechsel weich zur neuen Position; am PC und Tablet gleitet die Seitenleiste ein.
     */
    private void popTransform(Gfx g, double u) {
        double pt = popT.value;
        GameLayout.Rect p = lay.panel;
        if (lay.panelSide < 0) {
            g.translate((1 - pt) * 18 * u, 0);
            g.alpha(Mathx.clamp01(pt * 1.6));
            return;
        }
        double sc = 0.8 + 0.2 * pt;
        double ox = Mathx.clamp(lay.anchorX, p.x, p.x + p.w);
        double oy = Mathx.clamp(lay.anchorY, p.y, p.y + p.h);
        g.translate(popDX.value, popDY.value);
        g.translate(ox, oy);
        g.scale(sc, sc);
        g.translate(-ox, -oy);
        g.alpha(Mathx.clamp01(pt * 1.7));
    }

    private void drawUpgradePanel(Gfx g, double u) {
        if (selected == null) {
            return;
        }
        Tower t = selected;
        String stufe = "Stufe " + t.totalLevels() + (world.endless ? "" : "/15")
                + (t.pad != null ? "  ·  " + t.pad.label + " " + t.pad.bonusText() : "");
        g.save();
        popTransform(g, u);
        GameLayout.Rect p = lay.panel;
        double pp = lay.panelPad;
        double tipX = lay.anchorX - popDX.value;
        double tipY = lay.anchorY - popDY.value;
        switch (lay.mode) {
            case COMPACT_LAND: {
                double k = lay.k;
                Draw.glassPointer(g, p.x - pp, p.y - pp, p.w + 2 * pp, p.h + 2 * pp, 18 * k, tipX, tipY,
                        lay.panelSide < 0 ? 2 : lay.panelSide, 8 * k, u, t.type.color);
                double hh = 34 * k * (p.h / ((34 + 3 * 52 + 34 + 34 + 38 + 6 * 4) * k));
                TowerArt.drawIcon(g, t.type, p.x + hh * 0.5, p.y + hh / 2, hh * 0.34, app.time);
                g.text(t.type.label, p.x + hh * 1.0, p.y + hh * 0.34, Math.max(11, hh * 0.34), Theme.TEXT,
                        Gfx.ALIGN_LEFT, true);
                Draw.fit(g, stufe, p.x + hh * 1.0, p.y + hh * 0.74, Math.max(9, hh * 0.27), p.w - hh, Theme.MUTED, Gfx.ALIGN_LEFT, false);
                break;
            }
            case COMPACT_PORT: {
                double k = lay.k;
                Draw.glassPointer(g, p.x - pp, p.y - pp, p.w + 2 * pp, p.h + 2 * pp, 22 * k, tipX, tipY,
                        lay.panelSide < 0 ? 1 : lay.panelSide, 10 * k, u, t.type.color);
                int hair = Colors.withAlpha(0xFFFFFF, 0.07);
                for (int i = 1; i < 3; i++) {
                    Button tb = trackBtns[i];
                    g.fillRect((trackBtns[i - 1].x + trackBtns[i - 1].w + tb.x) / 2, tb.y + tb.h * 0.14, 1, tb.h * 0.72, hair);
                }
                double ay = specialBtn.y;
                g.fillRect(p.x + 4 * k, ay - 3 * k, p.w - 8 * k, 1, hair);
                g.fillRect(sellBtn.x - 2 * k, ay + specialBtn.h * 0.24, 1, specialBtn.h * 0.52, hair);
                // Kopf: Turm, Name, Stufe (und Pad-Bonus)
                double hh = GameLayout.POP_HEAD * k;
                double cy = p.y + hh / 2;
                double bob = Math.sin(time * 2.4) * 0.8 * k;
                TowerArt.drawIcon(g, t.type, p.x + hh * 0.45, cy + bob, hh * 0.36, app.time);
                if (t.pad != null) {
                    double cr = hh * 0.15;
                    double bx = p.x + hh * 0.45 + hh * 0.3;
                    double by = cy - hh * 0.26;
                    Neon.halo(g, bx, by, cr * 2, t.pad.color, 0.35);
                    g.fillCircle(bx, by, cr, t.pad.color);
                    Icons.draw(g, neontd.render.PathArt.padIcon(t.pad), bx, by, cr * 0.5, 0x0B0B12, 0);
                }
                double tx = p.x + hh * 1.0;
                double room = modeBtn.x - 8 * k - tx;
                double ns = Math.max(11, Math.min(hh * 0.5, 17 * u));
                double nw = Math.min(g.textWidth(t.type.label, ns, true), room);
                Draw.fit(g, t.type.label, tx, cy, ns, room, Theme.TEXT, Gfx.ALIGN_LEFT, true);
                String lv = world.endless ? "Stufe " + t.totalLevels() : "Stufe " + t.totalLevels() + "/15";
                if (t.pad != null) {
                    lv += "  ·  " + t.pad.bonusText();
                }
                Draw.cut(g, lv, tx + nw + 8 * k, cy + 0.5, Math.max(9, hh * 0.36), room - nw - 8 * k,
                        t.pad != null ? Colors.lighten(t.pad.color, 0.2) : Theme.MUTED, Gfx.ALIGN_LEFT, false);
                break;
            }
            default: {
                double hx = lay.panel.x;
                double hy = lay.panel.y;
                double hh = sellBtn.h;
                double hw = lay.panel.w * 0.5 - 6 * u;
                TowerArt.drawIcon(g, t.type, hx + hh * 0.55, hy + hh / 2, hh * 0.34, app.time);
                g.text(t.type.label, hx + hh * 1.0, hy + hh * 0.34, Math.max(11, hh * 0.3), Theme.TEXT, Gfx.ALIGN_LEFT, true);
                Draw.fit(g, stufe, hx + hh * 1.0, hy + hh * 0.7, Math.max(10, hh * 0.24), hw - hh * 1.1, Theme.MUTED, Gfx.ALIGN_LEFT, false);
                break;
            }
        }
        sellBtn.render(g);
        for (Button b : trackBtns) {
            b.render(g);
        }
        specialBtn.render(g);
        modeBtn.render(g);
        g.restore();
    }

    // ------------------------------------------------------------------------- Info-Panel (Hochformat)

    /** Im gestapelten Hochformat ist unter dem Shop Platz: Werte des gewählten Turms oder Vorschau der nächsten Welle. */
    private void drawInfoPanel(Gfx g, double u) {
        GameLayout.Rect p = lay.info;
        if (p.h < 70 * u) {
            return;
        }
        if (placing != null) {
            drawTowerInfo(g, placing, u);
        } else {
            drawWavePreview(g, u);
        }
    }

    private void drawTowerInfo(Gfx g, TowerType t, double u) {
        GameLayout.Rect p = lay.info;
        double x = p.x;
        double y = p.y;
        double w = p.w;
        double h = Math.min(p.h, 150 * u);
        Draw.card(g, x, y, w, h, 14 * u, 0);
        double pad = 12 * u;
        TowerArt.drawIcon(g, t, x + pad + 26 * u, y + pad + 26 * u, 26 * u, app.time);
        g.text(t.label, x + pad * 2 + 52 * u, y + pad + 12 * u, 17 * u, Theme.TEXT, Gfx.ALIGN_LEFT, true);
        g.text(t.tagline, x + pad * 2 + 52 * u, y + pad + 36 * u, 12 * u, Theme.TEXT_DIM, Gfx.ALIGN_LEFT, false);
        double cw = (w - pad * 2) / 3;
        double cy = y + pad + 52 * u + (h - pad * 2 - 52 * u) / 2 + 4 * u;
        UpgradeTrack[] tracks = UpgradeTrack.values();
        String[] vals = {
            Integer.toString(Mathx.roundToInt(t.range)),
            Integer.toString(t.damage),
            Mathx.round1(1.0 / t.interval) + "/s"
        };
        Icon[] icons = {Icon.RANGE, Icon.DAMAGE, Icon.SPEED};
        for (int i = 0; i < 3; i++) {
            double cx = x + pad + cw * i + cw / 2;
            Icons.draw(g, icons[i], cx - 22 * u, cy, 11 * u, tracks[i].color, 0);
            g.text(vals[i], cx - 6 * u, cy, 16 * u, Theme.TEXT, Gfx.ALIGN_LEFT, true);
        }
        g.text("Auf die Karte tippen oder ziehen", x + w / 2, y + h - 12 * u, 11 * u, Theme.MUTED,
                Gfx.ALIGN_CENTER, false);
    }

    private void drawWavePreview(Gfx g, double u) {
        GameLayout.Rect p = lay.info;
        double x = p.x;
        double y = p.y;
        double w = p.w;
        double h = Math.min(p.h, 230 * u);
        Draw.card(g, x, y, w, h, 14 * u, 0);
        double pad = 12 * u;
        WaveDef next = world.nextWave();
        if (next == null) {
            g.text("ALLE WELLEN GESTARTET", x + w / 2, y + h / 2, 14 * u, Theme.TEXT_DIM, Gfx.ALIGN_CENTER, true);
            return;
        }
        g.text("NÄCHSTE WELLE " + (world.waveIndex + 1), x + pad, y + pad + 8 * u, 13 * u, Theme.TEXT,
                Gfx.ALIGN_LEFT, true);
        g.text("Bonus +" + Fmt.compact(next.bonus), x + w - pad, y + pad + 8 * u, 12 * u, Theme.MONEY, Gfx.ALIGN_RIGHT, true);
        int rows = Math.min(next.groups.size(), 5);
        double tough = WaveFactory.toughness(world.waveIndex + 1);
        double top = y + pad + 28 * u;
        double rowH = Math.min(36 * u, (y + h - pad - top) / Math.max(1, rows));
        for (int i = 0; i < rows; i++) {
            WaveDef.Group gr = next.groups.get(i);
            double cy = top + rowH * i + rowH / 2;
            int c = Theme.enemyColor(gr.hp);
            EnemyArt.drawIcon(g, gr.type, x + pad + 16 * u, cy, Math.min(13 * u, rowH * 0.4), c);
            g.text(gr.count + "× " + gr.type.label, x + pad + 40 * u, cy, 14 * u, Theme.TEXT, Gfx.ALIGN_LEFT, true);
            g.text("HP " + (tough == 1 ? HpLabel.format(gr.hp) : HpLabel.format(gr.hp * tough)), x + w - pad, cy,
                    13 * u, c, Gfx.ALIGN_RIGHT, true);
        }
    }

    private String statText(Tower t, UpgradeTrack track, boolean next) {
        int lvl = t.level(track) + (next ? 1 : 0);
        TowerType type = t.type;
        switch (track) {
            case RANGE:
                if (type == TowerType.MINT) {
                    return "–";
                }
                return Integer.toString(Mathx.roundToInt(type.range * track.multAt(lvl) * t.perkRange
                        * (t.special == Special.LONGSHOT ? Special.LONGSHOT_RANGE : 1) * padFactor(t, track)));
            case DAMAGE:
                if (type == TowerType.BEACON) {
                    return "+" + Mathx.roundToInt(100 * Math.min(TowerType.BEACON_CAP,
                            TowerType.BEACON_DAMAGE + TowerType.BEACON_DAMAGE_PER_LEVEL * lvl)) + "%";
                }
                double d = type.damage * track.multAt(lvl) * t.perkDamage * padFactor(t, track);
                return Fmt.compact(d >= Tower.MAX_DAMAGE ? Tower.MAX_DAMAGE : Math.max(1, Mathx.roundToInt(d)));
            case SPEED:
            default: {
                if (type == TowerType.BEACON) {
                    return "+" + Mathx.roundToInt(100 * Math.min(TowerType.BEACON_CAP,
                            TowerType.BEACON_SPEED + TowerType.BEACON_SPEED_PER_LEVEL * lvl)) + "%";
                }
                double speed = UpgradeTrack.SPEED.multAt(lvl) * (t.special == Special.OVERCLOCK ? Special.OVERCLOCK_SPEED : 1)
                        * padFactor(t, track);
                return Mathx.round1(speed / type.interval) + "/s";
            }
        }
    }

    /** Beschriftung einer Upgrade-Kategorie; Münze und Kommando haben eigene Bedeutungen. */
    private static String trackLabel(Tower t, UpgradeTrack track) {
        if (t.type == TowerType.MINT) {
            return track == UpgradeTrack.DAMAGE ? "ERTRAG" : track == UpgradeTrack.SPEED ? "TAKT" : track.label;
        }
        if (t.type == TowerType.BEACON) {
            return track == UpgradeTrack.DAMAGE ? "STÄRKE" : track == UpgradeTrack.SPEED ? "TEMPO+" : track.label;
        }
        return track.label;
    }

    /** Upgrade-Kachel mit Reaktion: kurzer Hüpfer und Aufleuchten beim Kauf, Schütteln, wenn das Geld fehlt. */
    private void paintTrackRow(Gfx g, Button b, UpgradeTrack track) {
        if (selected == null) {
            return;
        }
        int i = track.ordinal();
        double shake = trackShake[i] > 0.01 ? Math.sin(time * 70) * trackShake[i] * 4 * app.vp.u : 0;
        double pop = 1 + 0.045 * trackPop[i].value;
        g.save();
        g.translate(shake, 0);
        g.scale(pop, pop);
        if (trackFlash[i] > 0.01) {
            double f = trackFlash[i];
            g.radialGlow(0, -b.h * 0.05, Math.max(b.w, b.h) * (0.45 + 0.25 * (1 - f)), Colors.withAlpha(track.color, 0.32 * f));
        }
        paintTrackBody(g, b, track);
        g.restore();
    }

    private void paintTrackBody(Gfx g, Button b, UpgradeTrack track) {
        Tower t = selected;
        String label = trackLabel(t, track);
        double w = b.w;
        double h = b.h;
        int lvl = t.level(track);
        int max = world.maxLevel(track);
        boolean maxed = lvl >= max;
        int cost = world.upgradeCost(t, track);
        boolean can = !maxed && world.money >= cost;
        double hv = b.hover.value;
        int c = track.color;
        double r = h * 0.24;
        double pressK = Math.max(hv * 0.6, b.press.value);
        if (pressK > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, r, Colors.withAlpha(0xFFFFFF, 0.06 * pressK));
        }
        boolean boosted = padTrack(t.pad) == track;
        int statColor = Theme.MUTED;
        if (boosted) {
            double pulse = 0.5 + 0.5 * Math.sin(app.time * 3.2);
            g.fillRoundRect(-w / 2, -h / 2, w, h, r, Colors.withAlpha(t.pad.color, 0.10 + 0.05 * pulse));
            g.strokeRoundRect(-w / 2 + 1, -h / 2 + 1, w - 2, h - 2, r, 1.6, Colors.withAlpha(t.pad.color, 0.6 + 0.3 * pulse));
            statColor = Colors.lighten(t.pad.color, 0.25);
        }
        boolean tile = w < h * 2.6;
        int pips = Math.min(lvl, UpgradeTrack.MAX_LEVEL);
        String master = lvl > UpgradeTrack.MAX_LEVEL ? "+" + (lvl - UpgradeTrack.MAX_LEVEL) : "";

        if (tile) {
            double labelSize = Math.max(8, h * 0.17);
            Icons.draw(g, trackIcon(track), -w / 2 + h * 0.2, -h * 0.31, h * 0.12, c, 0);
            g.text(label, -w / 2 + h * 0.38, -h * 0.31, labelSize, Theme.TEXT, Gfx.ALIGN_LEFT, true);
            if (boosted) {
                // als Plakette auf der oberen Kante, damit sie die Beschriftung nicht verdeckt
                double ph = Math.max(10, h * 0.2);
                String txt = t.pad.bonusText();
                double pw = ph * 1.4 + g.textWidth(txt, ph * 0.62, true);
                padPill(g, t.pad, w / 2 - h * 0.06 - pw, -h / 2, ph);
            }
            double pip = h * 0.05;
            double px0 = -w / 2 + h * 0.14;
            double fl = trackFlash[track.ordinal()];
            for (int i = 0; i < UpgradeTrack.MAX_LEVEL; i++) {
                double px = px0 + pip + i * pip * 2.9;
                boolean newest = i == pips - 1 && fl > 0.01;
                if (newest) {
                    g.fillCircle(px, -h * 0.04, pip * (1.6 + 1.4 * (1 - fl)), Colors.withAlpha(c, 0.35 * fl));
                }
                g.fillCircle(px, -h * 0.04, pip * (newest ? 1 + 0.6 * fl : 1), i < pips ? c : Theme.SURFACE3);
            }
            if (!master.isEmpty()) {
                g.text(master, px0 + pip * 2 + 5 * pip * 2.9, -h * 0.04, Math.max(8, h * 0.17), Theme.YELLOW,
                        Gfx.ALIGN_LEFT, true);
            }
            g.text(maxed ? statText(t, track, false) : "› " + statText(t, track, true), w / 2 - h * 0.1, -h * 0.04,
                    Math.max(8, h * 0.16), statColor, Gfx.ALIGN_RIGHT, boosted);
            double bh = h * 0.30;
            double by = h * 0.31;
            if (maxed) {
                g.text("MAX", 0, by, h * 0.2, Theme.MUTED, Gfx.ALIGN_CENTER, true);
            } else {
                int bc = can ? Theme.GREEN : Theme.RED;
                double bw = w - h * 0.2;
                g.fillRoundRect(-bw / 2, by - bh / 2, bw, bh, bh / 2, Colors.withAlpha(bc, can ? 0.2 : 0.1));
                String cs = Fmt.compact(cost);
                double fs = Math.max(9, Math.min(bh * 0.62, (bw - bh * 1.1) / Math.max(1, cs.length() * 0.62)));
                double tw = g.textWidth(cs, fs, true);
                double gem = bh * 0.2;
                double x0 = -(tw + gem * 2.5) / 2;
                Icons.draw(g, Icon.GEM, x0 + gem, by, gem, can ? Theme.MONEY : Colors.withAlpha(Theme.MONEY, 0.5), 0);
                g.text(cs, x0 + gem * 2.5, by, fs, can ? Theme.TEXT : Colors.withAlpha(Theme.RED, 0.9), Gfx.ALIGN_LEFT, true);
            }
            return;
        }

        Icons.draw(g, trackIcon(track), -w / 2 + h * 0.52, 0, h * 0.24, c, 0);
        double tx = -w / 2 + h * 1.0;
        double priceW = Math.min(w * (w < 240 ? 0.28 : 0.32), h * 1.5);
        double avail = (w / 2 - priceW - h * 0.12) - h * 0.1 - tx;
        double labelSize = Math.max(8, Math.min(h * 0.23, avail / Math.max(1, label.length() * 0.64)));
        g.text(label, tx, -h * 0.25, labelSize, Theme.TEXT, Gfx.ALIGN_LEFT, true);
        if (boosted) {
            padPill(g, t.pad, tx + g.textWidth(label, labelSize, true) + h * 0.12, -h * 0.25, Math.max(10, h * 0.26));
        }
        double pip = Math.min(h * 0.08, avail / (5 * 2.9 + (lvl > UpgradeTrack.MAX_LEVEL ? 3.5 : 0)));
        for (int i = 0; i < UpgradeTrack.MAX_LEVEL; i++) {
            double px = tx + pip + i * pip * 2.9;
            g.fillCircle(px, h * 0.02, pip, i < pips ? c : Theme.SURFACE3);
        }
        if (!master.isEmpty()) {
            g.text(master, tx + pip + 5 * pip * 2.9 - pip, h * 0.02, Math.max(8, Math.min(h * 0.22, pip * 2.6)), Theme.YELLOW,
                    Gfx.ALIGN_LEFT, true);
        }
        String cur = statText(t, track, false);
        String txt = maxed ? cur : cur + " › " + statText(t, track, true);
        g.text(txt, tx, h * 0.31, Math.max(8, Math.min(h * 0.2, avail / Math.max(1, txt.length() * 0.58))), statColor,
                Gfx.ALIGN_LEFT, boosted);

        double bw = priceW;
        double bh = h * 0.62;
        double bx = w / 2 - bw - h * 0.12;
        if (maxed) {
            g.text("MAX", bx + bw / 2, 0, h * 0.28, Theme.MUTED, Gfx.ALIGN_CENTER, true);
        } else {
            int bc = can ? Theme.GREEN : Theme.RED;
            g.fillRoundRect(bx, -bh / 2, bw, bh, bh / 2, Colors.withAlpha(bc, can ? 0.2 : 0.1));
            Icons.draw(g, Icon.GEM, bx + bw * 0.2, 0, bh * 0.18, can ? Theme.MONEY : Colors.withAlpha(Theme.MONEY, 0.5), 0);
            String cs = Fmt.compact(cost);
            double fs = Math.min(h * 0.3, Math.min(bw * 0.3, (bw * 0.6) / Math.max(1, cs.length() * 0.62)));
            g.text(cs, bx + bw * 0.4, 0, Math.max(8, fs), can ? Theme.TEXT : Colors.withAlpha(Theme.RED, 0.9),
                    Gfx.ALIGN_LEFT, true);
        }
        if (track != UpgradeTrack.SPEED) {
            g.fillRect(-w / 2 + h * 1.0, h / 2 + 1, w - h * 1.0, 1, Colors.withAlpha(0xFFFFFF, 0.08));
        }
    }

    /** Welche Fähigkeit verstärkt dieses Pad? */
    private static UpgradeTrack padTrack(neontd.level.Zone.Kind pad) {
        if (pad == null) {
            return null;
        }
        switch (pad) {
            case PAD_DAMAGE:
                return UpgradeTrack.DAMAGE;
            case PAD_RANGE:
                return UpgradeTrack.RANGE;
            case PAD_SPEED:
                return UpgradeTrack.SPEED;
            default:
                return null;
        }
    }

    /** Faktor, um den das Pad unter dem Turm diesen Wert erhöht (1 = kein Pad-Bonus). */
    private static double padFactor(Tower t, UpgradeTrack track) {
        return t.pad != null && padTrack(t.pad) == track ? 1 + t.pad.bonus() : 1;
    }

    /** Kleine Plakette „+25 %“ mit Pad-Symbol, links ausgerichtet bei (x, y). Liefert die Breite. */
    private static double padPill(Gfx g, neontd.level.Zone.Kind pad, double x, double y, double h) {
        String txt = pad.bonusText();
        double fs = h * 0.62;
        double tw = g.textWidth(txt, fs, true);
        double w = h * 1.05 + tw + h * 0.35;
        g.fillRoundRect(x, y - h / 2, w, h, h / 2, pad.color);
        Icons.draw(g, neontd.render.PathArt.padIcon(pad), x + h * 0.52, y, h * 0.24, 0x0B0B12, 0);
        g.text(txt, x + h * 0.95, y, fs, 0x0B0B12, Gfx.ALIGN_LEFT, true);
        return w;
    }

    private static Icon trackIcon(UpgradeTrack t) {
        switch (t) {
            case RANGE:
                return Icon.RANGE;
            case DAMAGE:
                return Icon.DAMAGE;
            case SPEED:
            default:
                return Icon.SPEED;
        }
    }

    private void paintSell(Gfx g, Button b) {
        if (selected == null) {
            return;
        }
        boolean armed = sellArmed > 0;
        double w = b.w;
        double h = b.h;
        int c = armed ? Theme.RED : Theme.MONEY;
        double hv = Math.max(b.hover.value, armed ? 1 : 0);
        double pk = Math.max(hv * 0.6, b.press.value);
        if (armed) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, Math.min(h / 2, 14 * app.vp.u), Colors.withAlpha(Theme.RED, 0.25));
        } else if (pk > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, Math.min(h / 2, 14 * app.vp.u), Colors.withAlpha(0xFFFFFF, 0.07 * pk));
        }
        boolean flat = w > h * 2.2 && h < 44;
        if (armed) {
            g.text("Sicher?", 0, -h * 0.02, Math.max(11, h * 0.34), Theme.TEXT, Gfx.ALIGN_CENTER, true);
        } else if (flat) {
            String v = Fmt.compact(world.sellValue(selected));
            double fs = Math.max(9, h * (lay.panelSide >= 0 ? 0.34 : 0.4));
            double tw = g.textWidth("Verkaufen", fs, true) + g.textWidth(v, fs, true) + h * 0.9;
            if (tw > w * 0.9) {
                fs *= w * 0.9 / tw;
                tw = w * 0.9;
            }
            double x0 = -tw / 2;
            g.text("Verkaufen", x0, 0, fs, Theme.TEXT, Gfx.ALIGN_LEFT, true);
            x0 += g.textWidth("Verkaufen", fs, true) + h * 0.2;
            Icons.draw(g, Icon.GEM, x0 + h * 0.13, 0, h * 0.12, Theme.MONEY, 0);
            g.text(v, x0 + h * 0.34, 0, fs, Theme.MONEY, Gfx.ALIGN_LEFT, true);
        } else {
            g.text("Verkaufen", 0, -h * 0.17, Math.max(10, h * 0.26), Theme.TEXT, Gfx.ALIGN_CENTER, true);
            Icons.draw(g, Icon.GEM, -h * 0.34, h * 0.22, h * 0.12, Theme.MONEY, 0);
            g.text(Fmt.compact(world.sellValue(selected)), -h * 0.14, h * 0.22, Math.max(10, h * 0.27),
                    Theme.MONEY, Gfx.ALIGN_LEFT, true);
        }
    }

    private void paintMode(Gfx g, Button b) {
        if (selected == null) {
            return;
        }
        double w = b.w;
        double h = b.h;
        double hv = b.hover.value;
        double pk = Math.max(hv * 0.6, b.press.value);
        if (lay.mode == GameLayout.Mode.COMPACT_PORT) {
            // Kopf des Popovers: Zielmodus als kleine Pille rechts, Tippen schaltet weiter
            double ch = h * 0.78;
            String lbl = selected.mode.label;
            double fs = Math.max(9, ch * 0.42);
            double cw = Math.min(w, ch * 1.25 + g.textWidth(lbl, fs, true) + ch * 0.5);
            double x0 = w / 2 - cw;
            g.fillRoundRect(x0, -ch / 2, cw, ch, ch / 2, Colors.withAlpha(0xFFFFFF, 0.07 + 0.06 * pk));
            g.save();
            g.translate(x0 + ch * 0.6, 0);
            g.rotate(b.press.value * 0.9);
            Icons.draw(g, Icon.TARGET, 0, 0, ch * 0.24, Theme.ACCENT, 0);
            g.restore();
            Draw.fit(g, lbl, x0 + ch * 1.05, 0, fs, cw - ch * 1.3, Theme.TEXT, Gfx.ALIGN_LEFT, true);
            return;
        }
        if (pk > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, Math.min(h / 2, 14 * app.vp.u), Colors.withAlpha(0xFFFFFF, 0.07 * pk));
        }
        Icons.draw(g, Icon.TARGET, -w / 2 + h * 0.55, 0, h * 0.24, Theme.MUTED, 0);
        double fs = Math.max(9, h * 0.32);
        if (w < 120) {
            g.text(selected.mode.label, w / 2 - h * 0.25, -h * 0.02, Math.max(8, Math.min(fs, (w - h * 1.1) / 5.5)),
                    Theme.TEXT, Gfx.ALIGN_RIGHT, true);
            return;
        }
        g.text("Ziel", -w / 2 + h * 1.0, -h * 0.02, Math.max(9, h * 0.26), Theme.MUTED, Gfx.ALIGN_LEFT, false);
        g.text(selected.mode.label, w / 2 - h * 0.35, -h * 0.02, fs, Theme.TEXT, Gfx.ALIGN_RIGHT, true);
    }

    // ------------------------------------------------------------------------------ Spezial-Upgrades

    private void openSpecials() {
        if (selected == null || overlay != Overlay.NONE) {
            return;
        }
        specialOptions.clear();
        branchOptions.clear();
        for (neontd.sim.Branch b : neontd.sim.Branch.of(selected.type)) {
            branchOptions.add(b);
        }
        if (arena != null) {
            // Arena: nur die beiden Joker der Woche – für alle gleich
            for (Special sp : arena.def.jokers) {
                if (sp.allowedFor(selected.type)) {
                    specialOptions.add(sp);
                }
            }
        } else {
            for (Special sp : Special.values()) {
                if (sp.allowedFor(selected.type) && (!progressOn || progress.owns(sp))) {
                    specialOptions.add(sp);
                }
            }
        }
        specialPage = 0;
        setOverlay(Overlay.SPECIAL);
    }

    /** Wie viele Spezial-Zeilen auf eine Seite passen. */
    private int specialPerPage() {
        double u = app.vp.u;
        double avail = app.vp.safeH() - 24 * u - 54 * u /* Titel */ - 58 * u /* Fußzeile */
                - branchOptions.size() * 56 * u;
        return Math.max(2, Math.min(6, (int) Math.floor(avail / (50 * u))));
    }

    private void buildSpecialButtons() {
        overlayUi.clear();
        Viewport vp = app.vp;
        double u = vp.u;
        int per = specialPerPage();
        int pages = Math.max(1, (specialOptions.size() + per - 1) / per);
        specialPage = Math.min(specialPage, pages - 1);
        double bw = Math.min(vp.safeW() * 0.92, 420 * u);
        double rh = 44 * u;
        double gap = 6 * u;
        int rows = Math.min(per, Math.max(0, specialOptions.size() - specialPage * per));
        int shown = Math.max(rows, specialOptions.isEmpty() && branchOptions.isEmpty() ? 2 : 0);
        double brh = 50 * u;
        double branchH = branchOptions.size() * (brh + gap);
        double total = 54 * u + branchH + shown * (rh + gap) + 52 * u;
        double top = Math.max(vp.insetT + 8 * u, vp.h / 2 - total / 2);
        double y = top + 54 * u;
        for (int i = 0; i < branchOptions.size(); i++) {
            final neontd.sim.Branch br = branchOptions.get(i);
            Button b = new Button(br.label, null, br.color, () -> buyBranch(br));
            b.painter = (g, btn) -> paintBranchRow(g, btn, br);
            b.bounds(vp.w / 2 - bw / 2, y, bw, brh);
            overlayUi.add(b).appearAfter(0.04 * i);
            y += brh + gap;
        }
        for (int i = 0; i < rows; i++) {
            final Special sp = specialOptions.get(specialPage * per + i);
            Button b = new Button(sp.label, null, sp.color, () -> chooseSpecial(sp));
            b.painter = (g, btn) -> paintSpecialRow(g, btn, sp);
            b.bounds(vp.w / 2 - bw / 2, y, bw, rh);
            overlayUi.add(b).appearAfter(0.04 * i);
            y += rh + gap;
        }
        y = top + 54 * u + branchH + shown * (rh + gap);
        double fh = 44 * u;
        boolean multi = pages > 1;
        double cw = multi ? (bw - gap) / 2 : bw;
        if (multi) {
            Button next = new Button("Seite " + (specialPage + 1) + "/" + pages, Icon.LOOP, Theme.TEXT, () -> {
                specialPage = (specialPage + 1) % pages;
                buildSpecialButtons();
            });
            next.bounds(vp.w / 2 - bw / 2, y, cw, fh);
            overlayUi.add(next);
        }
        Button cancel = new Button("Schließen", null, Theme.TEXT, () -> setOverlay(Overlay.NONE));
        cancel.bounds(multi ? vp.w / 2 + gap / 2 : vp.w / 2 - bw / 2, y, cw, fh);
        overlayUi.add(cancel);
    }

    private void buyBranch(neontd.sim.Branch br) {
        if (selected == null) {
            setOverlay(Overlay.NONE);
            return;
        }
        int cost = world.branchCost(selected, br);
        if (cost < 0) {
            deny(selected.rank >= 2 ? "Pfad voll ausgebaut" : "Dieser Turm folgt schon dem anderen Pfad");
            return;
        }
        int missing = world.branchLevelsMissing(selected, br);
        if (missing > 0) {
            deny("Erst " + missing + " Upgrade-Stufe" + (missing > 1 ? "n" : "") + " kaufen");
            return;
        }
        if (world.buyBranch(selected, br)) {
            showToast(br.label + " Rang " + selected.rank + ": " + br.desc(selected.rank), br.color);
            buildSpecialButtons();
        } else {
            deny("Zu wenig Geld (" + Fmt.compact(cost) + ")");
        }
    }

    private void paintBranchRow(Gfx g, Button b, neontd.sim.Branch br) {
        if (selected == null) {
            return;
        }
        double w = b.w;
        double h = b.h;
        Tower t = selected;
        boolean mine = t.branch == br.side();
        boolean other = t.branch != 0 && !mine;
        int cost = world.branchCost(t, br);
        int missing = world.branchLevelsMissing(t, br);
        boolean maxed = mine && t.rank >= 2;
        boolean can = cost > 0 && missing == 0 && world.money >= cost;
        double hv = b.hover.value;
        double r = h * 0.26;
        g.fillRoundRect(-w / 2, -h / 2, w, h, r, mine ? Colors.withAlpha(br.color, 0.16)
                : Colors.lerp(Theme.SURFACE2, Theme.SURFACE3, hv * 0.7 + b.press.value));
        g.save();
        g.alpha(other ? 0.4 : 1);
        Draw.iconBadge(g, -w / 2 + h * 0.55, 0, h * 0.3, Icon.BRANCH, br.color);
        double tx = -w / 2 + h * 1.05;
        double right = w / 2 - h * 0.25;
        double priceW = h * 1.6;
        double tw = right - priceW - tx;
        String head = br.label + (mine ? "  ·  Rang " + t.rank + "/2" : "");
        Draw.fit(g, head, tx, -h * 0.17, Math.max(9, h * 0.28), tw, Theme.TEXT, Gfx.ALIGN_LEFT, true);
        int showRank = maxed ? 2 : (mine ? t.rank + 1 : 1);
        Draw.fit(g, (maxed ? "" : "Rang " + showRank + ": ") + br.desc(showRank), tx, h * 0.24, Math.max(8, h * 0.21), tw,
                Theme.MUTED, Gfx.ALIGN_LEFT, false);
        g.restore();
        if (maxed) {
            Icons.draw(g, Icon.CHECK, right - h * 0.2, 0, h * 0.18, Theme.GREEN, 0);
        } else if (other) {
            g.text("gesperrt", right, 0, Math.max(8, h * 0.22), Theme.MUTED, Gfx.ALIGN_RIGHT, false);
        } else if (missing > 0) {
            Draw.fit(g, "ab " + neontd.sim.Branch.needLevels(mine ? t.rank + 1 : 1) + " Stufen", right, 0, Math.max(8, h * 0.22),
                    priceW, Theme.MUTED, Gfx.ALIGN_RIGHT, false);
        } else {
            Icons.draw(g, Icon.GEM, right - priceW + h * 0.1, 0, h * 0.13, can ? Theme.MONEY : Colors.withAlpha(Theme.MONEY, 0.5), 0);
            g.text(Fmt.compact(cost), right - priceW + h * 0.32, 0, Math.max(8, h * 0.3),
                    can ? Theme.TEXT : Colors.withAlpha(Theme.RED, 0.9), Gfx.ALIGN_LEFT, true);
        }
    }

    private void chooseSpecial(Special sp) {
        if (selected == null) {
            setOverlay(Overlay.NONE);
            return;
        }
        if (selected.special == sp) {
            return;
        }
        if (world.setSpecial(selected, sp)) {
            Tower t = selected;
            setOverlay(Overlay.NONE);
            showToast(sp.label + " eingebaut: " + sp.desc, sp.color);
        } else {
            deny("Zu wenig Geld (" + Fmt.compact(world.specialCost(selected)) + ")");
        }
    }

    private void drawSpecialOverlay(Gfx g, double u) {
        Viewport vp = app.vp;
        double a = Easing.outCubic(overlayIn);
        g.save();
        g.alpha(a);
        g.fillRect(0, 0, vp.w, vp.h, Colors.withAlpha(0x000000, 0.6));
        double bw = Math.min(vp.safeW() * 0.92, 420 * u);
        double top = overlayUi.buttons.isEmpty() ? vp.h / 2 : overlayUi.buttons.get(0).y - 54 * u;
        Button last = overlayUi.buttons.isEmpty() ? null : overlayUi.buttons.get(overlayUi.buttons.size() - 1);
        double bottom = last == null ? vp.h / 2 : last.y + last.h;
        double sx = vp.w / 2 - bw / 2 - 12 * u;
        double sw = bw + 24 * u;
        g.fillRoundRect(sx, top - 12 * u, sw, bottom - top + 28 * u, 22 * u, Theme.SURFACE);
        g.strokeRoundRect(sx, top - 12 * u, sw, bottom - top + 28 * u, 22 * u, 1, Theme.LINE);
        String name = selected == null ? "" : selected.type.label;
        g.text("Ausbau · " + name, sx + 20 * u, top + 10 * u, 18 * u, Theme.TEXT, Gfx.ALIGN_LEFT, true);
        if (specialOptions.isEmpty() && !branchOptions.isEmpty()) {
            Draw.fit(g, "Pfade schließen sich aus  ·  Spezials gibt es im Shop", sx + 20 * u, top + 34 * u,
                    Math.max(10, 12 * u), sw - 40 * u, Theme.MUTED, Gfx.ALIGN_LEFT, false);
        } else if (specialOptions.isEmpty()) {
            double y = top + 40 * u;
            String[] lines = selected != null && selected.type.passive
                    ? new String[] {"Hilfstürme tragen nur das Spezial ZINSEN.", "Kaufe es im Shop (Startseite)."}
                    : new String[] {"Noch keine Spezial-Upgrades für diesen Turm.", "Kaufe sie im Shop auf der Startseite."};
            for (String l : lines) {
                Draw.fit(g, l, sx + 20 * u, y, Math.max(11, 13 * u), sw - 40 * u, Theme.MUTED, Gfx.ALIGN_LEFT, false);
                y += 20 * u;
            }
        } else if (selected != null) {
            g.text((branchOptions.isEmpty() ? "" : "Pfade schließen sich aus  ·  ") + "Spezial: Einbau "
                    + Fmt.compact(world.specialCost(selected)) + " Geld, tauschbar",
                    sx + 20 * u, top + 34 * u, Math.max(10, 12 * u), Theme.MUTED, Gfx.ALIGN_LEFT, false);
        }
        overlayUi.render(g);
        g.restore();
    }

    private void paintSpecialRow(Gfx g, Button b, Special sp) {
        double w = b.w;
        double h = b.h;
        boolean active = selected != null && selected.special == sp;
        boolean can = selected != null && (active || world.money >= world.specialCost(selected));
        double hv = Math.max(b.hover.value, 0);
        double r = h * 0.26;
        g.fillRoundRect(-w / 2, -h / 2, w, h, r, active ? Colors.withAlpha(sp.color, 0.18)
                : Colors.lerp(Theme.SURFACE2, Theme.SURFACE3, hv * 0.7 + b.press.value));
        g.save();
        g.alpha(can ? 1 : 0.5);
        Draw.iconBadge(g, -w / 2 + h * 0.55, 0, h * 0.3, Icon.STAR, sp.color);
        double tx = -w / 2 + h * 1.05;
        double right = w / 2 - h * 0.25;
        double priceW = h * 1.5;
        double tw = right - priceW - tx;
        double fs = Math.max(9, h * 0.3);
        Draw.fit(g, sp.label, tx, -h * 0.17, fs, tw, Theme.TEXT, Gfx.ALIGN_LEFT, true);
        Draw.fit(g, sp.desc, tx, h * 0.24, Math.max(8, h * 0.22), tw, Theme.MUTED, Gfx.ALIGN_LEFT, false);
        g.restore();
        if (active) {
            Icons.draw(g, Icon.CHECK, right - h * 0.2, 0, h * 0.18, Theme.GREEN, 0);
            g.text("Aktiv", right - h * 0.55, 0, Math.max(8, h * 0.25), Theme.GREEN, Gfx.ALIGN_RIGHT, true);
        } else if (selected != null) {
            Icons.draw(g, Icon.GEM, right - priceW + h * 0.1, 0, h * 0.13, can ? Theme.MONEY : Colors.withAlpha(Theme.MONEY, 0.5), 0);
            g.text(Fmt.compact(world.specialCost(selected)), right - priceW + h * 0.32, 0, Math.max(8, h * 0.3),
                    can ? Theme.TEXT : Colors.withAlpha(Theme.RED, 0.9), Gfx.ALIGN_LEFT, true);
        }
    }

    /** Der Spezial-Platz im Upgrade-Panel: zeigt das eingebaute Spezial oder lädt zum Einbauen ein. */
    private void paintSpecial(Gfx g, Button b) {
        if (selected == null) {
            return;
        }
        double w = b.w;
        double h = b.h;
        Special sp = selected.special;
        neontd.sim.Branch br = neontd.sim.Branch.chosen(selected);
        int c = br != null ? br.color : (sp != null ? sp.color : Theme.CRYSTAL);
        boolean set = sp != null || br != null;
        double hv = b.hover.value;
        double r = h * 0.28;
        double pk = Math.max(hv * 0.6, b.press.value);
        if (pk > 0.01) {
            g.fillRoundRect(-w / 2, -h / 2, w, h, Math.min(h / 2, 14 * app.vp.u), Colors.withAlpha(0xFFFFFF, 0.07 * pk));
        }
        double ir = Math.min(h * 0.26, w * 0.12);
        Icons.draw(g, br != null ? Icon.BRANCH : Icon.STAR, -w / 2 + h * 0.55, 0, ir, c, 0);
        double tx = -w / 2 + h * 1.0;
        double avail = w / 2 - h * 0.2 - tx;
        String label = br != null ? br.label + " " + selected.rank : (sp != null ? sp.label : "Ausbau");
        double fs = Math.max(8, Math.min(h * 0.34, avail / Math.max(1, label.length() * 0.62)));
        if (w < 110) {
            g.text(label, w / 2 - h * 0.2, 0, Math.max(7, Math.min(h * 0.3, (w - h * 1.1) / Math.max(1, label.length() * 0.62))),
                    Theme.TEXT, Gfx.ALIGN_RIGHT, true);
            return;
        }
        g.text(label, tx, sp != null ? -h * 0.12 : 0, fs, set ? Colors.lighten(c, 0.3) : Theme.TEXT, Gfx.ALIGN_LEFT, true);
        if (sp != null) {
            g.text("tauschen", tx, h * 0.26, Math.max(7, h * 0.22), Theme.MUTED, Gfx.ALIGN_LEFT, false);
        }
    }

    // ---------------------------------------------------------------------------------------- Overlay

    private String newTowersText() {
        StringBuilder sb = new StringBuilder();
        int now = progress.level();
        for (int l = levelAtStart + 1; l <= now; l++) {
            for (TowerType t : Progress.unlockedAt(l)) {
                if (sb.length() > 0) {
                    sb.append(" + ");
                }
                sb.append(t.label);
            }
        }
        return sb.toString();
    }

    private void drawOverlay(Gfx g, double u) {
        if (overlay == Overlay.SPECIAL) {
            drawSpecialOverlay(g, u);
            return;
        }
        Viewport vp = app.vp;
        double a = Easing.outCubic(overlayIn);
        g.save();
        g.alpha(a);
        g.fillRect(0, 0, vp.w, vp.h, Colors.withAlpha(0x000000, overlay == Overlay.PAUSE ? 0.55 : 0.5));
        g.restore();
        double[] box = sheetBox();
        double sx = box[0];
        double sy = box[1] + (1 - sheetT.value) * 70 * u;
        double sw = box[2];
        double sh = box[3];
        g.save();
        g.alpha(a);
        // Blatt von unten: oben gerundet, unten bündig, mit Griff – wie die Blätter der Menüs
        g.fillRoundRect(sx, sy, sw, sh + 40 * u, 28 * u, Theme.SURFACE);
        g.fillRoundRect(vp.w / 2 - 18 * u, sy + 8 * u, 36 * u, 4 * u, 2 * u, Colors.withAlpha(0xFFFFFF, 0.18));
        String title;
        int color;
        switch (overlay) {
            case WON:
                title = world.endless ? "Lauf beendet" : "Geschafft!";
                color = Theme.GREEN;
                break;
            case LOST:
                title = world.endless ? "Lauf beendet" : "Verloren";
                color = Theme.RED;
                break;
            default:
                title = "Pause";
                color = Theme.TEXT;
                break;
        }
        double pad = Kit.MARGIN * u;
        boolean tight = sheetTight();
        double y = sy + (tight ? 36 : 48) * u;
        if (arena != null) {
            drawArenaSheet(g, sx, y, sw, pad, u);
            overlayUi.render(g);
            g.restore();
            return;
        }
        double ts = (tight ? 24 : Kit.T_TITLE) * u;
        g.text(title, sx + pad, y, ts, overlay == Overlay.PAUSE ? Theme.TEXT : color, Gfx.ALIGN_LEFT, true);
        String sub = level.name + (world.endless ? "  ·  Endlos" : "") + (editorReturn != null ? "  ·  Testspiel" : "");
        double titleW = g.textWidth(title, ts, true);
        Draw.cut(g, sub, sx + sw - pad, y + 2 * u, Kit.T_BODY * u, sw - 2 * pad - titleW - 14 * u, Theme.MUTED, Gfx.ALIGN_RIGHT,
                false);
        y += (tight ? 34 : 44) * u;
        if (overlay != Overlay.PAUSE) {
            if (overlay == Overlay.WON && !world.endless && level.builtin && progressOn) {
                // Sterne groß, nacheinander eingeblendet
                double scx = sx + sw / 2;
                double sr = (tight ? 15 : 24) * u;
                for (int i = 0; i < 3; i++) {
                    boolean on = i < starsRun;
                    double pop = Easing.outBack(Mathx.clamp01((overlayIn * 3 - 0.3 - i * 0.35) / 0.5));
                    double r = sr * (on ? Math.max(0.01, pop) : 1);
                    Draw.star(g, scx + (i - 1) * sr * 2.6, y + sr, r, on ? Theme.STAR : Theme.STAR_OFF, on);
                }
                y += sr * 2 + 10 * u;
                String why = starsRun >= 3 ? "Ohne ein verlorenes Leben – perfekt!" : starsRun == 2
                        ? "Mindestens die Hälfte der Leben behalten" : "Für drei Sterne: kein einziges Leben verlieren";
                g.text(why, scx, y + 6 * u, Kit.T_CAPTION * u, Theme.MUTED, Gfx.ALIGN_CENTER, false);
                y += 30 * u;
            }
            String stats;
            if (world.endless) {
                stats = "Welle " + world.clearedWaves() + "  ·  " + Fmt.compact(world.kills) + " Gegner";
            } else {
                stats = "Welle " + Math.min(world.waveIndex, world.totalWaves()) + "/" + world.totalWaves()
                        + "  ·  " + world.kills + " Gegner  ·  " + world.lives + " Leben";
            }
            Draw.fit(g, stats, sx + pad, y, Kit.T_ROW * u, sw - 2 * pad, Theme.TEXT, Gfx.ALIGN_LEFT, true);
            y += 26 * u;
            if (progressOn) {
                StringBuilder xp = new StringBuilder("+" + xpRun + " XP");
                if (progress.level() > levelAtStart) {
                    xp.append("  ·  Level ").append(levelAtStart).append(" → ").append(progress.level());
                }
                if (newRecord) {
                    xp.append("  ·  Neuer Rekord");
                }
                if (!medalText.isEmpty()) {
                    xp.append("  ·  ").append(medalText.charAt(0)).append(medalText.substring(1).toLowerCase());
                }
                int cr = (int) (progress.crystalsEarned - crystalsAtStart);
                if (cr > 0) {
                    xp.append("  ·  +").append(cr).append(" ◆");
                }
                Draw.fit(g, xp.toString(), sx + pad, y, Kit.T_BODY * u, sw - 2 * pad, Theme.MAGENTA, Gfx.ALIGN_LEFT, true);
                y += 23 * u;
                String nt = newTowersText();
                if (!nt.isEmpty()) {
                    Draw.fit(g, "Neu freigeschaltet: " + nt, sx + pad, y, Kit.T_CAPTION * u, sw - 2 * pad, Theme.GREEN, Gfx.ALIGN_LEFT,
                            true);
                } else if (overlay == Overlay.WON && !world.endless) {
                    Draw.fit(g, "Endlosmodus freigeschaltet – wie weit kommst du?", sx + pad, y, Kit.T_CAPTION * u, sw - 2 * pad,
                            Theme.MUTED, Gfx.ALIGN_LEFT, false);
                }
            }
        }
        overlayUi.render(g);
        g.restore();
    }

    /** Inhalt des Blatts in der Arena: Pause mit Zwischenstand bzw. Ergebnis mit Platz, Rekord und Abstand. */
    private void drawArenaSheet(Gfx g, double sx, double y, double sw, double pad, double u) {
        boolean pause = overlay == Overlay.PAUSE;
        String head = pause ? "Pause" : "Lauf beendet";
        g.text(head, sx + pad, y, Kit.T_TITLE * u, pause ? Theme.TEXT : Theme.ACCENT, Gfx.ALIGN_LEFT, true);
        double headW = g.textWidth(head, Kit.T_TITLE * u, true);
        Draw.cut(g, "Arena " + arena.label() + "  ·  " + level.name, sx + sw - pad, y + 2 * u, Kit.T_BODY * u,
                sw - 2 * pad - headW - 14 * u, Theme.MUTED, Gfx.ALIGN_RIGHT, false);
        y += 44 * u;
        if (pause) {
            String line = Fmt.points(world.score) + " Punkte  ·  ×" + Fmt.one(world.multiplier()) + "  ·  Welle "
                    + world.clearedWaves() + (liveRank > 0 ? "  ·  live Platz " + liveRank : "");
            Draw.fit(g, line, sx + pad, y + 4 * u, 14 * u, sw - 2 * pad, Theme.TEXT, Gfx.ALIGN_LEFT, true);
            return;
        }
        // Punkte groß, daneben Welle und Serie
        double count = Easing.outCubic(Mathx.clamp01(overlayIn * 1.3));
        String pts = Fmt.points(Math.round(world.score * count));
        double ps = 36 * u;
        g.text(pts, sx + pad, y + 14 * u, ps, Theme.TEXT, Gfx.ALIGN_LEFT, true);
        double pw = g.textWidth(pts, ps, true);
        g.text("Punkte", sx + pad + pw + 8 * u, y + 22 * u, 13 * u, Theme.MUTED, Gfx.ALIGN_LEFT, false);
        g.text("Welle " + world.clearedWaves(), sx + sw - pad, y + 4 * u, 13 * u, Theme.TEXT, Gfx.ALIGN_RIGHT, true);
        g.text("beste Serie " + world.bestStreak, sx + sw - pad, y + 24 * u, 12 * u, Theme.MUTED, Gfx.ALIGN_RIGHT, false);
        y += 50 * u;
        Draw.divider(g, sx + pad, y, sw - 2 * pad);
        y += 22 * u;
        // Wertung
        Leaderboard.ArenaResult r = arenaResult;
        if (r == null) {
            double ang = time * 7;
            g.beginPath();
            g.arc(sx + pad + 8 * u, y, 7 * u, ang, ang + Math.PI * 1.4);
            g.stroke(2 * u, Theme.ACCENT);
            g.text("Wird gewertet …", sx + pad + 24 * u, y, 14 * u, Theme.MUTED, Gfx.ALIGN_LEFT, true);
        } else if (r.ok) {
            int c = r.rank == 1 ? Theme.STAR : Theme.TEXT;
            String rank = "Platz " + r.rank + " von " + r.players;
            g.text(rank, sx + pad, y, 18 * u, c, Gfx.ALIGN_LEFT, true);
            double rw = g.textWidth(rank, 18 * u, true);
            if (r.record) {
                Draw.chip(g, sx + pad + rw + 10 * u, y - 12 * u, 24 * u, null, "Neuer Rekord", Theme.POS, true);
            } else {
                Draw.fit(g, "Dein Bestwert: " + Fmt.points(r.best), sx + sw - pad, y, 12 * u, sw - 2 * pad - rw - 16 * u,
                        Theme.MUTED, Gfx.ALIGN_RIGHT, false);
            }
            String gap = arenaGapText();
            if (gap != null) {
                Draw.fit(g, gap, sx + pad, y + 24 * u, 13 * u, sw - 2 * pad, Theme.MUTED, Gfx.ALIGN_LEFT, false);
            }
        } else {
            String msg;
            if ("offline".equals(r.error)) {
                msg = "Offline – der Lauf wird gesendet, sobald du online bist";
            } else if ("leer".equals(r.error)) {
                msg = "Keine Welle geschafft – dieser Lauf zählt nicht";
            } else if ("unbekannt".equals(r.error)) {
                msg = "Ohne Spielernamen keine Wertung (Profil → Name)";
            } else if ("woche".equals(r.error)) {
                msg = "Die Woche ist vorbei – die neue Arena wartet";
            } else {
                msg = "Die Wertung hat nicht geklappt";
            }
            Draw.fit(g, msg, sx + pad, y, 13 * u, sw - 2 * pad, Theme.MUTED, Gfx.ALIGN_LEFT, false);
            if (newRecord) {
                Draw.fit(g, "Neuer persönlicher Bestwert", sx + pad, y + 22 * u, 13 * u, sw - 2 * pad, Theme.POS,
                        Gfx.ALIGN_LEFT, true);
            }
        }
        y += 50 * u;
        if (progressOn && xpRun > 0) {
            StringBuilder xp = new StringBuilder("+" + xpRun + " XP");
            if (progress.level() > levelAtStart) {
                xp.append("  ·  Level ").append(levelAtStart).append(" → ").append(progress.level());
            }
            int cr = (int) (progress.crystalsEarned - crystalsAtStart);
            if (cr > 0) {
                xp.append("  ·  +").append(cr).append(" ◆");
            }
            Draw.fit(g, xp.toString(), sx + pad, y, 12 * u, sw - 2 * pad, Theme.MAGENTA, Gfx.ALIGN_LEFT, true);
        }
    }

    /** "Noch 12.400 bis Platz 2 · Mia" bzw. "Vorsprung 4.200 auf Mia" aus der frisch geladenen Rangliste. */
    private String arenaGapText() {
        if (arenaList == null || arenaList.isEmpty()) {
            return null;
        }
        Leaderboard.ArenaEntry mine = null;
        for (Leaderboard.ArenaEntry e : arenaList) {
            if (e.mine) {
                mine = e;
                break;
            }
        }
        if (mine == null) {
            return null;
        }
        Leaderboard.ArenaEntry above = null;
        Leaderboard.ArenaEntry below = null;
        for (Leaderboard.ArenaEntry e : arenaList) {
            if (e.mine) {
                continue;
            }
            if (e.score >= mine.score && (above == null || e.score < above.score)) {
                above = e;
            }
            if (e.score < mine.score && (below == null || e.score > below.score)) {
                below = e;
            }
        }
        if (above != null) {
            return "Noch " + Fmt.points(above.score - mine.score + 1) + " bis Platz " + above.rank + " · " + above.name;
        }
        if (below != null) {
            return "Vorsprung " + Fmt.points(mine.score - below.score) + " auf " + below.name;
        }
        return "Noch niemand sonst in dieser Woche – fordere jemanden heraus!";
    }

    // ----------------------------------------------------------------------------------------- Eingabe

    private int cardAt(double x, double y) {
        if (!tilesVisible()) {
            return -1;
        }
        for (int i = 0; i < cards.length; i++) {
            if (cards[i].contains(x, y) && cards[i].appear.value > 0.3) {
                return i;
            }
        }
        return -1;
    }

    private Button[] panelButtons() {
        return new Button[] {sellBtn, trackBtns[0], trackBtns[1], trackBtns[2], specialBtn, modeBtn};
    }

    @Override
    public void pointerDown(double x, double y, boolean touch) {
        touchMode = touch;
        if (overlay != Overlay.NONE) {
            overlayUi.pointerDown(x, y);
            return;
        }
        if (pending && placing != null && ghostOnMap) {
            double[] c = confirmButtons();
            if (Mathx.dist(x, y, c[0], c[1]) <= c[4] * 1.15) {
                if (ghostValid) {
                    placeTower(placing, ghostX, ghostY);
                    placing = null;
                    pending = false;
                    ghostOnMap = false;
                } else {
                    deny(world.checkPlacement(ghostX, ghostY) == World.PlaceCheck.ON_PATH
                            ? "Nicht auf der Gegnerspur" : "Hier kann nicht gebaut werden");
                }
                return;
            }
            if (Mathx.dist(x, y, c[2], c[3]) <= c[4] * 1.15) {
                cancelPlacing();
                return;
            }
        }
        if (selected != null) {
            for (Button b : panelButtons()) {
                if (b.contains(x, y)) {
                    b.press.target = 1;
                    pressedPanel = b;
                    return;
                }
            }
        }
        if (ui.pointerDown(x, y)) {
            return;
        }
        int ci = cardAt(x, y);
        if (ci >= 0) {
            cardDown = true;
            dragging = false;
            dragType = cardType(ci);
            dragX0 = x;
            dragY0 = y;
            cards[ci].press.target = 1;
            return;
        }
        if (onChrome(x, y)) {
            return;
        }
        if (onMap(x, y)) {
            mapPressed = true;
            double wx = toWorldX(x, y);
            double wy = toWorldY(x, y);
            if (placing != null) {
                if (pending && touch && ghostOnMap) {
                    // Relatives Ziehen: Der Turm behält seinen Abstand zum Finger und bewegt sich 1:1 mit, egal wo der
                    // Finger aufsetzt – kein Sprung, und der Finger verdeckt den Turm nicht.
                    double gsx = lay.screenX(ghostX, ghostY, world.height);
                    double gsy = lay.screenY(ghostX, ghostY);
                    grabbing = true;
                    grabDX = gsx - x;
                    grabDY = gsy - y;
                    return;
                }
                grabbing = false;
                pending = false;
                updateGhost(x, y, touch ? TOUCH_LIFT * app.vp.u : 0);
                return;
            }
            Tower hit = world.towerAt(wx, wy, 18 / lay.mapScale);
            select(hit == selected ? null : hit);
            if (hit != null && hit == selected) {
                sellArmed = 0;
            }
        } else if (placing == null && selected != null && !panelContains(x, y)) {
            select(null);
        }
    }

    private boolean panelContains(double x, double y) {
        double p = lay.panelPad;
        GameLayout.Rect r = lay.panel;
        return x >= r.x - p && y >= r.y - p && x <= r.x + r.w + p && y <= r.y + r.h + p;
    }

    /** Hochformat-Handy: Tippt der Finger auf schwebende Bedienteile über der Karte (Kopfzeile, Turmleiste, Panel)? */
    private boolean onChrome(double x, double y) {
        if (lay.mode != GameLayout.Mode.COMPACT_PORT) {
            return false;
        }
        double pad = 4 * lay.k;
        GameLayout.Rect h = lay.hud;
        if (lay.hudOverlay && y >= h.y - pad && y <= h.y + h.h + pad) {
            return true;
        }
        if (selected != null) {
            return panelContains(x, y);
        }
        return placing == null && tilesVisible() && lay.tray.contains(x, y);
    }

    private void updateGhost(double sx, double sy, double offsetY) {
        dismissIntroBanner();
        ghostOnMap = onMap(sx, sy - offsetY);
        ghostX = toWorldX(sx, sy - offsetY);
        ghostY = toWorldY(sx, sy - offsetY);
        if (placing != null) {
            ghostValid = ghostOnMap && world.checkPlacement(ghostX, ghostY) == World.PlaceCheck.OK;
        }
    }

    @Override
    public void pointerMove(double x, double y, boolean pressed, boolean touch) {
        if (!pressed) {
            touchMode = touch;
        }
        if (overlay != Overlay.NONE) {
            overlayUi.pointerMove(x, y, !touch);
            return;
        }
        ui.pointerMove(x, y, !touch);
        for (Button c : cards) {
            c.hover.target = (!touch && c.contains(x, y)) ? 1 : 0;
        }
        for (Button b : panelButtons()) {
            b.hover.target = (!touch && selected != null && b.contains(x, y)) ? 1 : 0;
            if (pressedPanel == b && !b.contains(x, y)) {
                b.press.target = 0;
            }
        }
        double u = app.vp.u;
        if (cardDown && pressed) {
            if (!dragging && Mathx.dist(x, y, dragX0, dragY0) > 12 * u) {
                if (canBuild(dragType) && world.money >= world.buildCost(dragType)) {
                    dragging = true;
                    placing = dragType;
                    select(null);
                } else {
                    cardDown = false;
                    deny(canBuild(dragType) ? "Zu wenig Geld für " + dragType.label
                            : dragType.label + " ab Spielerlevel " + dragType.unlockLevel);
                }
            }
            if (dragging) {
                updateGhost(x, y, touch ? TOUCH_LIFT * u : 0);
            }
            return;
        }
        if (placing != null) {
            if (touch && pressed && mapPressed) {
                if (grabbing) {
                    updateGhost(x + grabDX, y + grabDY, 0);
                } else {
                    updateGhost(x, y, TOUCH_LIFT * u);
                }
            } else if (!touch) {
                updateGhost(x, y, 0);
            }
        } else if (!touch && !pressed) {
            hoverTower = onMap(x, y) ? world.towerAt(toWorldX(x, y), toWorldY(x, y), 6) : null;
        }
    }

    @Override
    public void pointerUp(double x, double y, boolean touch) {
        if (overlay != Overlay.NONE) {
            overlayUi.pointerUp(x, y);
            return;
        }
        if (pressedPanel != null) {
            Button b = pressedPanel;
            pressedPanel = null;
            b.press.target = 0;
            if (b.contains(x, y) && selected != null && b.onClick != null) {
                b.onClick.run();
            }
            return;
        }
        if (ui.pointerUp(x, y)) {
            return;
        }
        if (cardDown) {
            cardDown = false;
            for (Button c : cards) {
                c.press.target = 0;
            }
            if (dragging) {
                dragging = false;
                double offset = touch ? TOUCH_LIFT * app.vp.u : 0;
                updateGhost(x, y, offset);
                if (touch && ghostOnMap) {
                    // Finger weg: Der Turm schwebt weiter und wartet auf den Haken (verschieben geht per Ziehen auf der Karte).
                    pending = true;
                    showToast("Verschieben, dann Haken zum Bauen", placing.color);
                } else if (ghostOnMap && ghostValid) {
                    placeTower(dragType, ghostX, ghostY);
                    placing = null;
                    ghostOnMap = false;
                } else {
                    if (ghostOnMap) {
                        deny("Hier kann nicht gebaut werden");
                    }
                    placing = null;
                    ghostOnMap = false;
                }
            } else {
                // Antippen: Platzierungsmodus ein-/ausschalten
                if (placing == dragType) {
                    cancelPlacing();
                } else {
                    beginPlacing(dragType, true);
                }
            }
            return;
        }
        if (mapPressed) {
            mapPressed = false;
            grabbing = false;
            if (placing != null && touch && ghostOnMap) {
                pending = true;
            } else if (placing != null && onMap(x, y)) {
                updateGhost(x, y, 0);
                if (ghostValid) {
                    placeTower(placing, ghostX, ghostY);
                    placing = null;
                    ghostOnMap = false;
                } else {
                    deny(world.checkPlacement(ghostX, ghostY) == World.PlaceCheck.ON_PATH
                            ? "Nicht auf der Gegnerspur" : "Hier kann nicht gebaut werden");
                }
            }
        }
    }

    private void placeTower(TowerType type, double wx, double wy) {
        Tower t = world.placeTower(type, wx, wy);
        if (t == null && world.money < world.buildCost(type)) {
            deny("Zu wenig Geld");
        }
    }

    @Override
    public void pointerCancel() {
        ui.cancel();
        overlayUi.cancel();
        cardDown = false;
        dragging = false;
        mapPressed = false;
        grabbing = false;
        pressedPanel = null;
        if (placing != null && ghostOnMap) {
            ghostOnMap = false;
        }
    }

    @Override
    public boolean key(String code, boolean ctrl) {
        if (overlay != Overlay.NONE) {
            return false;
        }
        switch (code) {
            case "Space":
            case "Enter":
                startWave();
                return true;
            case "KeyP":
                setOverlay(Overlay.PAUSE);
                return true;
            case "KeyG":
                if (pageCount() > 1) {
                    flipShopPage();
                    return true;
                }
                return false;
            case "KeyR":
                openSpecials();
                return true;
            case "KeyF":
                cycleSpeed();
                return true;
            case "KeyQ":
                buyUpgrade(UpgradeTrack.RANGE);
                return true;
            case "KeyW":
                buyUpgrade(UpgradeTrack.DAMAGE);
                return true;
            case "KeyE":
                buyUpgrade(UpgradeTrack.SPEED);
                return true;
            case "KeyH":
                if (lay.compact()) {
                    toggleRail();
                    return true;
                }
                return false;
            case "Tab":
                if (selected != null) {
                    selected.mode = selected.mode.next();
                }
                return true;
            case "Delete":
            case "KeyX":
                sellSelected();
                return true;
            case "RightClick":
                if (placing != null) {
                    cancelPlacing();
                } else {
                    select(null);
                }
                return true;
            default:
                break;
        }
        if (code.startsWith("Digit") && code.length() == 6) {
            int i = code.charAt(5) - '1';
            if (i >= 0 && i < cards.length && cardType(i) != null) {
                if (placing == cardType(i)) {
                    cancelPlacing();
                } else {
                    beginPlacing(cardType(i), false);
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean back() {
        if (overlay == Overlay.PAUSE || overlay == Overlay.SPECIAL) {
            setOverlay(Overlay.NONE);
        } else if (overlay != Overlay.NONE) {
            return true;
        } else if (placing != null) {
            cancelPlacing();
        } else if (selected != null) {
            select(null);
        } else {
            setOverlay(Overlay.PAUSE);
        }
        return true;
    }

    // ------------------------------------------------------------------------------ Zugriff für Tests

    World world() {
        return world;
    }

    @Override
    public double[] worldToScreen(double wx, double wy) {
        return new double[] {lay.screenX(wx, wy, world.height), lay.screenY(wx, wy)};
    }

    /** Kurzer Zustandstext für Browser-Tests (Geld, Leben, Welle, Türme, Kartenmaßstab …). */
    public String debugState() {
        return "money=" + Fmt.whole(world.money) + " lives=" + world.lives + " wave=" + world.waveIndex + " cleared="
                + world.clearedWaves() + " towers=" + world.towers.size() + " kills=" + world.kills + " endless="
                + world.endless + " state=" + world.state + " overlay=" + overlay + " mapScale="
                + Mathx.round1(lay.mapScale * 1000) / 1000 + " rail=" + Mathx.round1(railT.value * 10) / 10 + " mode="
                + lay.mode + " rotated=" + lay.rotated + " selected=" + (selected != null) + " arena=" + (arena != null)
                + " score=" + world.score + " streak=" + world.streak + " result="
                + (arenaResult == null ? "none" : (arenaResult.ok ? "rank" + arenaResult.rank : arenaResult.error));
    }

    /** Die Spielwelt – für Screenshot-Werkzeug und Tests (z. B. Türme direkt setzen). */
    public World testWorld() {
        return world;
    }

    /**
     * Bildschirmposition eines Bedienelements – für Screenshot-Werkzeug und Tests. Namen: {@code tile0..tile4},
     * {@code start}, {@code toggle}, {@code speed}, {@code auto}, {@code pause}, {@code track0..track2}, {@code sell},
     * {@code mode}, {@code confirm}/{@code cancel} (schwebender Turm), {@code ov0..ov2} (Schaltflächen der Einblendung), {@code world:x,y} (Weltkoordinaten). @return {x, y} oder {@code null}
     */
    public double[] anchor(String name) {
        Button b = null;
        if (name.startsWith("tile")) {
            b = cards[name.charAt(4) - '0'];
        } else if (name.startsWith("track")) {
            b = trackBtns[name.charAt(5) - '0'];
        } else if (name.equals("confirm") || name.equals("cancel")) {
            if (!pending || placing == null || !ghostOnMap) {
                return null;
            }
            double[] c = confirmButtons();
            return name.equals("confirm") ? new double[] {c[0], c[1]} : new double[] {c[2], c[3]};
        } else if (name.startsWith("ov")) {
            int i = name.charAt(2) - '0';
            b = i < overlayUi.buttons.size() ? overlayUi.buttons.get(i) : null;
        } else if (name.startsWith("world:")) {
            String[] xy = name.substring(6).split(",");
            double wx = Double.parseDouble(xy[0]);
            double wy = Double.parseDouble(xy[1]);
            return new double[] {lay.screenX(wx, wy, world.height), lay.screenY(wx, wy)};
        } else {
            switch (name) {
                case "start":
                    b = startBtn;
                    break;
                case "toggle":
                    b = toggleBtn;
                    break;
                case "speed":
                    b = speedBtn;
                    break;
                case "auto":
                    b = autoBtn;
                    break;
                case "pause":
                    b = pauseBtn;
                    break;
                case "sell":
                    b = sellBtn;
                    break;
                case "mode":
                    b = modeBtn;
                    break;
                case "special":
                    b = specialBtn;
                    break;
                case "pager":
                    b = pagerBtn;
                    break;
                default:
                    break;
            }
        }
        if (b == pagerBtn && !pagerBtn.visible) {
            return null;
        }
        return b == null ? null : new double[] {b.cx(), b.cy()};
    }

    GameLayout layoutInfo() {
        return lay;
    }

    Button towerTile(int i) {
        return cards[i];
    }

    Button startButton() {
        return startBtn;
    }

    Button toggleButton() {
        return toggleBtn;
    }

    void forceOpenForTest(boolean open) {
        railWanted = open;
        railT.snap(open ? 1 : 0);
        applyLayout();
    }

    // ------------------------------------------------------------------------------------------- Ereignisse

    /** Ergänzt die Standard-Effekte um Spielfluss-Reaktionen (Banner, Verlust, Ende, Profil). */
    private final class Listener extends GameFx {
        Listener(Effects fx) {
            super(fx);
        }

        @Override
        public void onWaveStarted(int index, WaveDef wave) {
            boolean boss = hasBoss(wave);
            boolean quiet = world.endless && !boss && (index + 1) % 10 != 0;
            if (!quiet) {
                showBanner("WELLE " + (index + 1), boss ? "TITAN!" : wave.totalEnemies() + " Gegner",
                        boss ? Theme.RED : Theme.CYAN, 2.4);
            }
        }

        @Override
        public void onWaveCleared(int index, int bonus) {
            // Feier an der Basis: grüner Ring, Funkenfontäne
            for (neontd.physics.Path p : world.paths) {
                double ex = p.x(p.pointCount() - 1);
                double ey = p.y(p.pointCount() - 1);
                fx.ring(ex, ey, 120, Theme.GREEN, 0.75);
                fx.ring(ex, ey, 70, Colors.lighten(Theme.GREEN, 0.5), 0.5);
                fx.sparks(ex, ey - 10, -Math.PI / 2, Math.PI * 0.9, 22, 230, Theme.GREEN);
            }
            int xp = 0;
            if (progressOn) {
                int before = progress.level();
                double c0 = progress.crystalsEarned;
                xp = progress.onWaveCleared(index + 1, hasBoss(world.waveAt(index)), world.endless);
                if (progress.onPlayedDay(app.today())) {
                    int streak = progress.streakNow(app.today());
                    if (streak >= 2) {
                        showToast("Serie: " + streak + " Tage in Folge!", Theme.ORANGE);
                    }
                }
                if (arena != null) {
                    // Arena: keine anderen Bestenlisten
                } else if (neontd.progress.Daily.isDaily(level.id)) {
                    String key = "dailyreward-" + level.id;
                    if (index + 1 >= neontd.progress.Daily.REWARD_WAVE && progress.stat(key) == 0) {
                        progress.stats.put(key, 1.0);
                        progress.earnCrystals(neontd.progress.Daily.REWARD);
                        showBanner("TAGES-CHALLENGE", "Welle " + (index + 1) + " – +" + neontd.progress.Daily.REWARD
                                + " Kristalle", Theme.ACCENT, 3.0);
                    }
                    app.board.submit(level.id, index + 1, null);
                } else if (world.endless && level.builtin) {
                    app.board.submit(neontd.save.Leaderboard.BOARD_ENDLESS, index + 1, level.name);
                }
                crystalsWave = (int) (progress.crystalsEarned - c0 - (progress.level() > before
                        ? Progress.LEVEL_UP_CRYSTALS * (progress.level() - before) : 0));
                xpRun += xp;
                if (progress.level() > before) {
                    onLevelUp(before, progress.level());
                }
                commitStats();
                saveSoon = true; // erst nach dem Simulationsschritt speichern, nicht mittendrin
            }
            showToast("Welle geschafft!  +" + Fmt.compact(bonus) + (xp > 0 ? "  ·  +" + xp + " XP" : "")
                    + (crystalsWave > 0 ? "  ·  +" + crystalsWave + " Kristalle" : ""), Theme.GREEN);
        }

        @Override
        public void onEnemyKilled(neontd.sim.Enemy e, int reward) {
            super.onEnemyKilled(e, reward);
            if (!progressOn) {
                return;
            }
            if (e.type == EnemyType.BOSS) {
                progress.addMetric(Metric.BOSSES, 1);
            } else if (e.type == EnemyType.ARMORED || e.type == EnemyType.SHIELD || e.type == EnemyType.HEALER
                    || e.type == EnemyType.GHOST) {
                progress.addMetric(Metric.ELITES, 1);
            }
        }

        @Override
        public void onTowerPlaced(Tower t) {
            super.onTowerPlaced(t);
            if (progressOn) {
                progress.addMetric(Metric.BUILDS, 1);
            }
        }

        @Override
        public void onTowerUpgraded(Tower t, UpgradeTrack track) {
            super.onTowerUpgraded(t, track);
            if (progressOn) {
                progress.addMetric(Metric.UPGRADES, 1);
            }
        }

        @Override
        public void onSpecialSet(Tower t, Special special) {
            super.onSpecialSet(t, special);
            if (progressOn) {
                progress.addMetric(Metric.SPECIALS, 1);
            }
        }

        @Override
        public void onEnemyLeaked(neontd.sim.Enemy e, int livesLost) {
            super.onEnemyLeaked(e, livesLost);
            livesPulse.snap(1);
            heartPop.kick(8);
        }

        @Override
        public void onArenaWave(int index, long points, boolean early, int streak) {
            scorePulse = 1;
            showSplit();
            updateLiveRank(true);
            if (streak > 0 && streak % 5 == 0 && streak <= World.STREAK_MAX) {
                showBanner("SERIE " + streak, "Multiplikator ×" + Fmt.one(world.multiplier())
                        + (streak == World.STREAK_MAX ? " – Maximum!" : ""), Theme.STAR, 2.2);
            }
        }

        @Override
        public void onStreakBroken(int streak) {
            if (streak >= 3) {
                showToast("Serie gerissen – ×" + Fmt.one(1 + World.STREAK_STEP * Math.min(World.STREAK_MAX, streak))
                        + " → ×1,0", Theme.NEG);
                fx.shake = Math.max(fx.shake, 6);
            }
        }

        @Override
        public void onGameEnded(boolean won) {
            endDelay = 0;
            endArenaRun();
            if (!won) {
                fx.shake = 14;
            }
            if (progressOn && !ended) {
                ended = true;
                commitStats();
                progress.gamesPlayed++;
                if (won) {
                    int lv = progress.level();
                    int gain = progress.onWon(level.id);
                    xpRun += gain;
                    if (level.builtin && !neontd.progress.Daily.isDaily(level.id)) {
                        starsRun = LevelDef.starsFor(true, world.lives, world.level.startLives);
                        int newStars = progress.onStars(level.id, starsRun);
                        if (newStars > 0) {
                            xpRun += Progress.STAR_XP * newStars;
                            app.board.submit(neontd.save.Leaderboard.BOARD_STARS, progress.totalStars(), null);
                        }
                    }
                    if (progress.level() > lv) {
                        onLevelUp(lv, progress.level());
                    }
                }
                app.saves.endRun(level.id);
                app.commitProgress();
                if (app.cloud.connected()) {
                    app.cloud.sync();
                }
            }
        }
    }

    private static boolean hasBoss(WaveDef wave) {
        for (WaveDef.Group gr : wave.groups) {
            if (gr.type == EnemyType.BOSS) {
                return true;
            }
        }
        return false;
    }
}
