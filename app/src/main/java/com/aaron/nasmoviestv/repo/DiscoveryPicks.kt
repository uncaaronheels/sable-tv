package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.core.stremio.StremioMeta

/** Explicit small collections when there is no TMDB key. Not a substitute for database discovery. */
internal object DiscoveryPicks {
    private data class Pick(val id: String, val name: String, val year: Int, val genres: List<String>, val studio: String? = null, val christmas: Boolean = false, val type: String = "movie")
    private val picks = listOf(
        Pick("tt0099785", "Home Alone", 1990, listOf("Comedy", "Family"), christmas = true),
        Pick("tt0104431", "Home Alone 2: Lost in New York", 1992, listOf("Comedy", "Family"), christmas = true),
        Pick("tt0319343", "Elf", 2003, listOf("Comedy", "Family", "Fantasy"), christmas = true),
        Pick("tt0104940", "The Muppet Christmas Carol", 1992, listOf("Comedy", "Family", "Drama"), "Disney", true),
        Pick("tt0111070", "The Santa Clause", 1994, listOf("Comedy", "Family", "Fantasy"), "Disney", true),
        Pick("tt0338348", "The Polar Express", 2004, listOf("Animation", "Adventure", "Family"), christmas = true),
        Pick("tt4729430", "Klaus", 2019, listOf("Animation", "Adventure", "Comedy", "Family"), christmas = true),
        Pick("tt0087056", "A Christmas Story", 1983, listOf("Comedy", "Family"), christmas = true),
        Pick("tt0110357", "The Lion King", 1994, listOf("Animation", "Adventure", "Drama", "Family"), "Disney"),
        Pick("tt2294629", "Frozen", 2013, listOf("Animation", "Adventure", "Comedy", "Family"), "Disney"),
        Pick("tt3521164", "Moana", 2016, listOf("Animation", "Adventure", "Comedy", "Family"), "Disney"),
        Pick("tt0114709", "Toy Story", 1995, listOf("Animation", "Adventure", "Comedy"), "Pixar"),
        Pick("tt0266543", "Finding Nemo", 2003, listOf("Animation", "Adventure", "Comedy"), "Pixar"),
        Pick("tt2380307", "Coco", 2017, listOf("Animation", "Adventure", "Drama"), "Pixar"),
        Pick("tt0371746", "Iron Man", 2008, listOf("Action", "Adventure", "Sci-Fi"), "Marvel"),
        Pick("tt0848228", "The Avengers", 2012, listOf("Action", "Adventure", "Sci-Fi"), "Marvel"),
        Pick("tt1825683", "Black Panther", 2018, listOf("Action", "Adventure", "Sci-Fi"), "Marvel"),
        Pick("tt0800369", "Thor", 2011, listOf("Action", "Adventure", "Fantasy"), "Marvel"),
        Pick("tt0458339", "Captain America: The First Avenger", 2011, listOf("Action", "Adventure", "Sci-Fi"), "Marvel"),
        Pick("tt2015381", "Guardians of the Galaxy", 2014, listOf("Action", "Adventure", "Sci-Fi"), "Marvel"),
        Pick("tt3498820", "Captain America: Civil War", 2016, listOf("Action", "Adventure", "Sci-Fi"), "Marvel"),
        Pick("tt1211837", "Doctor Strange", 2016, listOf("Action", "Adventure", "Fantasy"), "Marvel"),
        Pick("tt4154756", "Avengers: Infinity War", 2018, listOf("Action", "Adventure", "Sci-Fi"), "Marvel"),
        Pick("tt4154796", "Avengers: Endgame", 2019, listOf("Action", "Adventure", "Sci-Fi"), "Marvel"),
        Pick("tt0076759", "Star Wars: A New Hope", 1977, listOf("Action", "Adventure", "Sci-Fi"), "Star Wars"),
        Pick("tt0080684", "The Empire Strikes Back", 1980, listOf("Action", "Adventure", "Sci-Fi"), "Star Wars"),
        Pick("tt3748528", "Rogue One: A Star Wars Story", 2016, listOf("Action", "Adventure", "Sci-Fi"), "Star Wars"),
        Pick("tt0468569", "The Dark Knight", 2008, listOf("Action", "Crime", "Drama"), "DC"),
        Pick("tt0451279", "Wonder Woman", 2017, listOf("Action", "Adventure", "Fantasy"), "DC"),
        Pick("tt1877830", "The Batman", 2022, listOf("Action", "Crime", "Drama"), "DC"),
        Pick("tt1837492", "Gravity Falls", 2012, listOf("Animation", "Adventure", "Comedy"), "Disney", type = "series"),
        Pick("tt9140560", "WandaVision", 2021, listOf("Action", "Comedy", "Drama", "Sci-Fi"), "Marvel", type = "series"),
        Pick("tt8111088", "The Mandalorian", 2019, listOf("Action", "Adventure", "Sci-Fi"), "Star Wars", type = "series"),
        Pick("tt2193021", "Arrow", 2012, listOf("Action", "Adventure", "Crime"), "DC", type = "series"),
        Pick("tt17047510", "The Santa Clauses", 2022, listOf("Comedy", "Drama", "Family"), "Disney", true, "series"),
    )
    fun match(type: String, studios: List<String>, christmas: Boolean): List<StremioMeta> = picks.asSequence()
        .filter { it.type == type && (!christmas || it.christmas) && (studios.isEmpty() || studios.any { studio -> studio.equals(it.studio, true) }) }
        .map { StremioMeta(it.id, it.type, it.name, poster = "https://images.metahub.space/poster/medium/${it.id}/img", year = it.year, genres = it.genres) }
        .toList()
}
