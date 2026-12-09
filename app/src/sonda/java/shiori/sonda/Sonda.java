package shiori.sonda;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Extensión de prueba de Shiori ("sonda"). Se compila contra las bibliotecas ORIGINALES (como una extensión
 * de verdad) y se carga dentro de la app con el mismo cargador de clases que las extensiones. Cada prueba
 * hereda o usa una parte de la API compartida (Kotlin, corrutinas, kotlinx.serialization, OkHttp, Okio,
 * Jsoup, RxJava, Injekt, QuickJS, androidx.preference y la API de Mihon). Si R8 hubiera sellado o quitado
 * algo, la clase de esa prueba no se podría cargar (LinkageError), como pasó con MangaMillion en la v1.0.51.
 *
 * Cada línea del informe empieza por OK, AVISO o FALLO.
 */
public final class Sonda {
    private Sonda() {
    }

    public static String ejecutar(Context context) {
        List<String> lineas = new ArrayList<>();
        prueba(lineas, "kotlinx.serialization: heredar AbstractDecoder (lo que rompió MangaMillion)", () -> Pruebas.decodificador());
        prueba(lineas, "kotlinx.serialization: Json", () -> Pruebas.json());
        prueba(lineas, "Kotlin: heredar AbstractList", () -> Pruebas.kotlin());
        prueba(lineas, "Corrutinas: heredar CoroutineDispatcher", () -> Pruebas.corrutinas());
        prueba(lineas, "OkHttp: interceptor y EventListener propios", () -> Pruebas.okhttp());
        prueba(lineas, "Okio: heredar ForwardingSource", () -> Pruebas.okio());
        prueba(lineas, "Jsoup: analizar HTML y NodeVisitor", () -> Pruebas.jsoup());
        prueba(lineas, "RxJava: heredar Subscriber", () -> Pruebas.rx());
        prueba(lineas, "API de Mihon: heredar HttpSource (con Injekt)", () -> Pruebas.fuente());
        prueba(lineas, "androidx.preference: heredar EditTextPreference", () -> Pruebas.preferencia(context));
        try {
            String r = Pruebas.quickjs();
            lineas.add("OK   QuickJS (JavaScript): " + r);
        } catch (UnsatisfiedLinkError e) {
            lineas.add("AVISO QuickJS (JavaScript) no disponible en este dispositivo: " + e.getMessage());
        } catch (Throwable e) {
            lineas.add("FALLO QuickJS (JavaScript): " + e);
        }
        StringBuilder out = new StringBuilder();
        for (String l : lineas) out.append(l).append('\n');
        return out.toString();
    }

    private interface Prueba {
        String ejecutar() throws Exception;
    }

    private static void prueba(List<String> lineas, String nombre, Prueba prueba) {
        try {
            String r = prueba.ejecutar();
            lineas.add("OK   " + nombre + (r == null || r.isEmpty() ? "" : " (" + r + ")"));
        } catch (Throwable e) {
            // En la sonda sí se captura todo: lo que interesa es informar de qué falla.
            lineas.add("FALLO " + nombre + ": " + e);
        }
    }
}
