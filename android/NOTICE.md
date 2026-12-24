# Listen third-party notices

Listen uses [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor/tree/87dea8c68c654025d6eeb8dea80f1c211c2f5d32)
by Team NewPipe and contributors, licensed under [GPL version 3 or later](LICENSE).
The linked revision matches the JitPack dependency in app/build.gradle.

The Gradle wrapper (Gradle, Inc.), AndroidX including Media3, Compose, Room
and WorkManager (Android Open Source Project), Kotlin and coroutines
(JetBrains), and OkHttp and Okio (Square) are provided under the
[Apache License 2.0](LICENSE-APACHE).

Extractor dependencies include [nanojson](https://github.com/TeamNewPipe/nanojson/tree/e9d656ddb49a412a5a0a5d5ef20ca7ef09549996)
and [jsoup](https://jsoup.org/license) (MIT), [protobuf](https://github.com/protocolbuffers/protobuf)
(BSD 3-Clause) and [Rhino](https://github.com/mozilla/rhino) (MPL 2.0).
The APK retains embedded dependency notices. Use
`./gradlew :app:dependencies --configuration releaseRuntimeClasspath` to
inspect the complete resolved dependency graph.
