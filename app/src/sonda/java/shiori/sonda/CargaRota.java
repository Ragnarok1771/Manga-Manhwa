package shiori.sonda;

import shiori.sonda.ausente.Ausente;

/** Hereda de una clase que no está en la sonda: al cargarla salta NoClassDefFoundError (un LinkageError). */
public class CargaRota extends Ausente {
    public CargaRota() {
        super();
    }
}
