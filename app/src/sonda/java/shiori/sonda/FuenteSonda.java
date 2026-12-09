package shiori.sonda;

import eu.kanade.tachiyomi.source.online.HttpSource;

/** Una fuente mínima, como la de cualquier extensión (sin conectarse a ninguna web). */
final class FuenteSonda extends HttpSource {
    @Override
    public String getName() {
        return "Sonda de Shiori";
    }

    @Override
    public String getBaseUrl() {
        return "https://sonda.invalid";
    }

    @Override
    public String getLang() {
        return "es";
    }

    @Override
    public boolean getSupportsLatest() {
        return false;
    }
}
