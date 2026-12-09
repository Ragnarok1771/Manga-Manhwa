package shiori.sonda;

import java.io.IOException;

import okhttp3.Interceptor;
import okhttp3.Response;

/**
 * Interceptor que, al ejecutarse en un hilo de OkHttp, necesita una clase que no existe: reproduce el
 * cierre de la v1.0.51 (un LinkageError dentro de la cadena de interceptores de una extensión).
 */
public final class InterceptorRoto implements Interceptor {
    @Override
    public Response intercept(Chain chain) throws IOException {
        new CargaRota();
        return chain.proceed(chain.request());
    }
}
