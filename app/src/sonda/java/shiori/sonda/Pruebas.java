package shiori.sonda;

import android.content.Context;

import kotlin.jvm.internal.IntCompanionObject;
import kotlinx.serialization.builtins.BuiltinSerializersKt;
import kotlinx.serialization.json.Json;
import okhttp3.OkHttpClient;
import okio.Buffer;
import rx.Observable;

/** Cada prueba en su método: si una clase no carga, solo falla esa prueba. */
final class Pruebas {
    private Pruebas() {
    }

    static String decodificador() {
        Integer valor = new DecodificadorSonda().decodeSerializableValue(BuiltinSerializersKt.serializer(IntCompanionObject.INSTANCE));
        if (valor == null || valor != 7) throw new IllegalStateException("valor " + valor);
        return "7";
    }

    static String json() {
        Integer valor = Json.Default.decodeFromString(BuiltinSerializersKt.serializer(IntCompanionObject.INSTANCE), "42");
        if (valor == null || valor != 42) throw new IllegalStateException("valor " + valor);
        return "42";
    }

    static String kotlin() {
        ListaSonda lista = new ListaSonda();
        if (lista.size() != 3 || !"b".equals(lista.get(1))) throw new IllegalStateException();
        return "3 elementos";
    }

    static String corrutinas() {
        DespachadorSonda d = new DespachadorSonda();
        d.isDispatchNeeded(kotlin.coroutines.EmptyCoroutineContext.INSTANCE);
        return "";
    }

    static String okhttp() {
        OkHttpClient client = new OkHttpClient.Builder()
            .addInterceptor(new InterceptorSonda())
            .eventListener(new EventosSonda())
            .build();
        return client.interceptors().size() + " interceptor";
    }

    static String okio() throws Exception {
        Buffer destino = new Buffer();
        FuenteOkioSonda fuente = new FuenteOkioSonda(new Buffer().writeUtf8("hola"));
        fuente.read(destino, 10);
        if (!"hola".equals(destino.readUtf8())) throw new IllegalStateException();
        return "";
    }

    static String jsoup() {
        org.jsoup.nodes.Document doc = org.jsoup.Jsoup.parse("<div><p class='a'>x</p><p>y</p></div>");
        if (!"x".equals(doc.select("p.a").text())) throw new IllegalStateException();
        VisitanteSonda visitante = new VisitanteSonda();
        doc.body().traverse(visitante);
        return visitante.elementos + " nodos";
    }

    static String rx() {
        SuscriptorSonda s = new SuscriptorSonda();
        Observable.just(1, 2, 3).subscribe(s);
        if (s.suma != 6 || !s.terminado) throw new IllegalStateException("suma " + s.suma);
        return "";
    }

    static String fuente() {
        FuenteSonda fuente = new FuenteSonda();
        if (fuente.getClient() == null) throw new IllegalStateException("sin cliente");
        return "id " + fuente.getId();
    }

    static String preferencia(Context context) {
        PreferenciaSonda p = new PreferenciaSonda(context);
        p.setText("hola");
        if (!p.cambiada) throw new IllegalStateException();
        return "";
    }

    static String quickjs() {
        app.cash.quickjs.QuickJs js = app.cash.quickjs.QuickJs.create();
        try {
            Object r = js.evaluate("1 + 1");
            return "1 + 1 = " + r;
        } finally {
            js.close();
        }
    }
}
