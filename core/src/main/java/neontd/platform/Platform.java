package neontd.platform;

import java.util.function.Consumer;
import neontd.save.Http;

/** Alles, was das Spiel von der Umgebung (Browser, Desktop) braucht. */
public interface Platform {
    /** Dauerhafter Speicher für eigene Level, Profil und Spielstände. */
    KeyValueStore store();

    /** Wird vorrangig mit dem Finger bedient (Hinweis für Größen und Hilfetexte). */
    boolean touchPrimary();

    /** Kann die Anwendung beendet werden (nur Desktop)? */
    default boolean canQuit() {
        return false;
    }

    default void quit() {
    }

    /** Aktuelle Uhrzeit in Millisekunden seit 1970 (für Zeitstempel der Spielstände). */
    default double nowMillis() {
        return 0;
    }

    /** Versatz der Ortszeit gegenüber UTC in Millisekunden (für den Tageswechsel der Aufgaben). */
    default double localOffsetMillis() {
        return 0;
    }

    /** Netzwerkzugriff für den Cloud-Speicher oder {@code null}, wenn die Plattform keinen anbietet. */
    default Http http() {
        return null;
    }

    /** Fragt Text ab (Name, Token, Code). {@code result} bekommt den Text oder {@code null} bei Abbruch. */
    default void prompt(String title, String initial, Consumer<String> result) {
        result.accept(null);
    }

    /** Kopiert Text in die Zwischenablage; {@code done} meldet, ob es geklappt hat. */
    default void copyText(String text, Consumer<Boolean> done) {
        done.accept(false);
    }

    /** Öffnet eine Internetadresse im Browser (z. B. die GitHub-Seite zum Erstellen eines Tokens). */
    default void openUrl(String url) {
    }

    /** Zeigt die Unterstützen-Seite (Ko-fi); Plattformen ohne eigene Darstellung öffnen den Link im Browser. */
    default void openSupport(String url, String embedUrl) {
        openUrl(url);
    }

    /** Bittet den Browser, den Speicher dauerhaft zu halten (verhindert das Aufräumen durch das System). */
    default void requestPersistentStorage() {
    }

    /**
     * Legt ein Texteingabefeld über das Bild an oder liefert {@code null}, wenn die Plattform keines hat (dann nimmt
     * das Spiel die Eingabe selbst über Tasten bzw. {@link #prompt} entgegen). {@code onSubmit} läuft bei Enter/Fertig.
     */
    default TextInput createTextInput(String placeholder, int maxLength, Runnable onSubmit) {
        return null;
    }

    /** Stand „Zum Home-Bildschirm“ oder {@code null}, wenn die Plattform keine Web-App ist (Desktop, Tests). */
    default InstallInfo installInfo() {
        return null;
    }

    /** Öffnet den Installations-Dialog des Browsers (nur wenn {@link InstallInfo#canPrompt}); {@code done}: installiert? */
    default void promptInstall(Consumer<Boolean> done) {
        done.accept(false);
    }

    /** Sprache des Geräts bzw. Browsers ("de" oder "en"); {@code null} = Deutsch (Tests). */
    default String language() {
        return null;
    }

    /** Die Sprache wurde im Spiel umgestellt (z. B. um Texte außerhalb der Zeichenfläche nachzuziehen). */
    default void languageChanged(String lang) {
    }

    /** Kurzbeschreibung von Gerät und Umgebung für das Login-Log (z. B. "iPhone · Safari · App"). */
    default String describe() {
        return "";
    }
}
