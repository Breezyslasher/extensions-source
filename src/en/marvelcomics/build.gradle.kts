import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "Marvel Comics"
    versionCode = 1
    contentWarning = ContentWarning.SAFE
    libVersion = "1.6"

    source {
        baseUrl = "https://www.marvelcomicsapp.com"
        lang = "en"
    }

    deeplink {
        path("/series/..*")
        path("/issues/..*")
        path("/reading-guides/..*")
        path("/characters/..*")
        path("/creators/..*")
    }
}
