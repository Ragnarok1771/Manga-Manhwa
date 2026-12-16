package com.mangamanhwa.app.data.covers

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult

/**
 * Carga de verdad una portada con el cargador de imágenes de la app (el mismo de las tarjetas, con sus fuentes y
 * su caché): si se puede descodificar, sirve (y queda en la caché, así la tarjeta no la vuelve a pedir); si da un
 * error de la web (404…) o los datos no son una imagen, no sirve; si falla la red, no se sabe.
 */
object CoverImageCheck {
    suspend fun check(context: Context, url: String): CoverCheck {
        val loader = SingletonImageLoader.get(context)
        val request = ImageRequest.Builder(context).data(url).size(300, 430).build()
        return when (val result = loader.execute(request)) {
            is SuccessResult -> CoverCheck.VALID
            is ErrorResult -> CoverErrors.classify(result.throwable)
            else -> CoverCheck.UNREACHABLE
        }
    }
}
