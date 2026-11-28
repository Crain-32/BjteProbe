# Third-party software in bprobe

The `bprobe` executable (`./gradlew :cli:bprobe`, `cli/build/bprobe`) is one file: a shell header in front of a jar
that holds BjteProbe's classes and those of its runtime libraries. Two of those libraries come from outside this
repository. Their license texts are in `third-party/<library>/` here, and in the executable under
`META-INF/licenses/<library>/`; `bprobe --version` names both.

| Library | Version | License | Used for | Source |
|---|---|---|---|---|
| Lanterna (`com.googlecode.lanterna:lanterna`) | 3.1.5 | LGPL-3.0 (or later): `third-party/lanterna/COPYING.LESSER`, with the GPL-3.0 it adds to, `COPYING` | the TUI, `bprobe --tui` | https://github.com/mabe02/lanterna; [lanterna-3.1.5-sources.jar](https://repo1.maven.org/maven2/com/googlecode/lanterna/lanterna/3.1.5/lanterna-3.1.5-sources.jar) |
| SnakeYAML (`org.yaml:snakeyaml`) | 2.7 | Apache-2.0: `third-party/snakeyaml/LICENSE` (no NOTICE in its jar, sources jar or pom) | reading applications' YAML configuration (the `spring` module) | https://bitbucket.org/snakeyaml/snakeyaml; [snakeyaml-2.7-sources.jar](https://repo1.maven.org/maven2/org/yaml/snakeyaml/2.7/snakeyaml-2.7-sources.jar) |

Both are included unmodified. Lanterna's classes are the `com/googlecode/lanterna/**` entries of the executable's
jar, which a user may replace with a modified Lanterna (LGPL-3.0 §4).

The versions are those in `gradle/libs.versions.toml`; `ExecutableTest` checks that this table, `bprobe --version`
and the libraries inside the executable agree. BjteProbe itself is licensed under the LGPL-3.0 ([LICENSE](LICENSE),
with the GPL-3.0 it adds to in [COPYING](COPYING)).
