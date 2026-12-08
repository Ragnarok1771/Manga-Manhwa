package com.mangamanhwa.app.data.remote

/** Traducción al español de las etiquetas de MangaDex que se muestran como géneros. */
object GenreNames {
    private val spanish = mapOf(
        // Géneros
        "Action" to "Acción",
        "Adventure" to "Aventura",
        "Boys' Love" to "Boys' Love",
        "Comedy" to "Comedia",
        "Crime" to "Crimen",
        "Drama" to "Drama",
        "Fantasy" to "Fantasía",
        "Girls' Love" to "Girls' Love",
        "Historical" to "Histórico",
        "Horror" to "Terror",
        "Isekai" to "Isekai",
        "Magical Girls" to "Chicas mágicas",
        "Mecha" to "Mecha",
        "Medical" to "Médico",
        "Mystery" to "Misterio",
        "Philosophical" to "Filosófico",
        "Psychological" to "Psicológico",
        "Romance" to "Romance",
        "Sci-Fi" to "Ciencia ficción",
        "Slice of Life" to "Recuentos de la vida",
        "Sports" to "Deportes",
        "Superhero" to "Superhéroes",
        "Thriller" to "Suspense",
        "Tragedy" to "Tragedia",
        "Wuxia" to "Wuxia",
        // Temáticas
        "Aliens" to "Alienígenas",
        "Animals" to "Animales",
        "Cooking" to "Cocina",
        "Crossdressing" to "Crossdressing",
        "Delinquents" to "Delincuentes",
        "Demons" to "Demonios",
        "Genderswap" to "Cambio de género",
        "Ghosts" to "Fantasmas",
        "Gyaru" to "Gyaru",
        "Harem" to "Harem",
        "Mafia" to "Mafia",
        "Magic" to "Magia",
        "Mahjong" to "Mahjong",
        "Martial Arts" to "Artes marciales",
        "Military" to "Militar",
        "Monster Girls" to "Chicas monstruo",
        "Monsters" to "Monstruos",
        "Music" to "Música",
        "Ninja" to "Ninjas",
        "Office Workers" to "Oficinistas",
        "Police" to "Policía",
        "Post-Apocalyptic" to "Postapocalíptico",
        "Reincarnation" to "Reencarnación",
        "Reverse Harem" to "Harem inverso",
        "Samurai" to "Samuráis",
        "School Life" to "Vida escolar",
        "Supernatural" to "Sobrenatural",
        "Survival" to "Supervivencia",
        "Time Travel" to "Viajes en el tiempo",
        "Traditional Games" to "Juegos tradicionales",
        "Vampires" to "Vampiros",
        "Video Games" to "Videojuegos",
        "Villainess" to "Villana",
        "Virtual Reality" to "Realidad virtual",
        "Zombies" to "Zombis",
        // Contenido
        "Ecchi" to "Ecchi",
        "Gore" to "Gore",
        "Sexual Violence" to "Violencia sexual",
    )

    /** Etiquetas que solo se muestran con el contenido +18 activado. */
    private val adult = setOf("Gore", "Sexual Violence")

    fun isAdult(englishName: String): Boolean = englishName in adult

    /** Devuelve el nombre en español, o null si la etiqueta no se muestra como género. */
    fun spanishOrNull(englishName: String): String? = spanish[englishName]

    /** El nombre en inglés de un género en español (para comparar con fuentes en inglés). */
    fun englishOf(spanishName: String): String? = spanish.entries.firstOrNull { it.value == spanishName }?.key
}
