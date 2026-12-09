package shiori.sonda.ausente;

/**
 * Se compila para poder escribir {@code CargaRota}, pero NO se mete en la sonda (sonda.jar): así, al
 * cargar {@code CargaRota} en el móvil salta un NoClassDefFoundError, igual que una extensión que
 * depende de algo que esta versión de Shiori no tiene.
 */
public class Ausente {
    public int valor() {
        return 1;
    }
}
