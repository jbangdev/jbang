## Maven mirrors that just work

If you sit behind Nexus or Artifactory - or just want to stop hitting Maven Central's rate limits - mirrors in your `~/.m2/settings.xml` now work properly: `.netrc` credentials for the mirror's own host are actually used (they used to be silently dropped, giving a 401), and errors name the mirror and the HTTP status:

```xml
<mirror>
<id>company</id>
<mirrorOf>*</mirrorOf>
<url>https://nexus.mycompany.com/repository/maven-public/</url>
</mirror>
```

Don't want to touch Maven's settings? Point just JBang at a mirror:

```bash
jbang config set repos-mirror https://nexus.mycompany.com/repository/maven-public/
jbang config set repos-mirror central=google-central   # only mirror Central
```

Maven Central itself is now reached at `repo.maven.apache.org`, same as Maven. See [Configuration](https://www.jbang.dev/documentation/guide/latest/configuration.html) for the details.

## `~/.jbang-netrc`

JBang now also reads `~/.jbang-netrc` and merges it with `~/.netrc` per host. Handy when another tool that reads `~/.netrc` chokes on JBang-specific keys like `jbang-auth gh-auth` - keep those in `~/.jbang-netrc` and leave the login/password where they are.

## `jbang skill`

AI coding agents are a lot better at JBang when they know how to use it. `jbang skill` installs our [agent skills](https://github.com/jbangdev/agent-skills) straight into the agents on your machine - Claude Code, Codex, OpenCode, Pi and others:

```bash
jbang skill list
jbang skill install
```

See [Agent Skills](https://www.jbang.dev/documentation/guide/latest/agent-skills.html).

## Help you can actually read

`jbang --help` and the subcommand help are now grouped, with a bit of prose and examples instead of a wall of options. Try `jbang run --help`.

## Several `//JAVA` lines now combine properly

When a script and the files it pulls in with `//SOURCES` ask for different Java versions, JBang now picks one that satisfies all of them:

| `//JAVA` lines | JBang uses |
|---|---|
| `17+` and `21+` | `21+` |
| `17+` and `21` | `21` |
| `17` and `21` | `17` - with a warning |

Before, a bug meant JBang could pick a version that was too old for one of the files.

`//JAVA 17` (no `+`) means exactly 17, as it always has. If that conflicts with another `//JAVA`, the main script wins and you get a warning - if newer versions are fine, just add a `+`. See [Java versions](https://www.jbang.dev/documentation/guide/latest/javaversions.html).

## Fixes worth calling out

- Security: upgraded jsoup and the HTTP client stack for CVE-2026-40542, CVE-2026-64607, CVE-2026-54399 and CVE-2026-54428.
- No more final field mutation warnings from Gson on Java 26+.
- Truncated downloads are now reported - and not cached - on JDK 24+, instead of failing with "Premature EOF".
- `//SOURCES` that point back at a file through `..` no longer recurse forever.
- The native binary no longer crashes with some locales, e.g. "English (World)" on Windows.
- A broken local catalog gives one readable warning instead of an exception, and JSON errors in catalogs are reported properly.
- `jbang init` no longer deletes existing files or leaves half-written output behind when it fails.
- `.netrc` `gh-auth`/`glab-auth` no longer mistake a tool's warning on stderr for the token.
- Dependency resolution uses Maven's path conflict resolver, so JBang picks the same versions Maven does.
- `jbang version --update` honours `JBANG_USE_NATIVE` and installs the native build.
- `jbang build --native` works from an existing jar, and fat jars keep service providers from all dependencies.

## Thanks

A big thanks to everyone who contributed to this release: @arnabnandy7, @imeerkhurram, @gelatoni-xh, @mukel, @bartoszpop, @arimu1, @Bhumika-SN, @instreest, @sagarrsharmaa, @toyeshhm, @UgurcanGursen and @wfouche - and to @quintesse for the reviews and second opinions.

Have fun!
