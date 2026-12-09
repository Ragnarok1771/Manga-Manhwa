package shiori.sonda;

import java.io.IOException;

import okhttp3.Interceptor;
import okhttp3.Response;

final class InterceptorSonda implements Interceptor {
    @Override
    public Response intercept(Chain chain) throws IOException {
        return chain.proceed(chain.request().newBuilder().header("X-Sonda", "1").build());
    }
}
