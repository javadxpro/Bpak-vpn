# Configured libbox source-build details

This branch configures the PR, debug, release, and manual build workflows to
source-build the GPL-3.0 sing-box `libbox.aar` rather than download a prebuilt
binary. The latest verified public release is v0.1.4 and does not include
libbox. No successful current-branch AAR build, APK packaging run, or runtime
integration test has been recorded. Accordingly, this file documents the
intended reproduction path; it does not assert that a v0.2.0 APK containing
libbox has been published.

## Exact upstream source pins

- sing-box source: tag `v1.14.9`, commit
  `45705f2fd5aaece9b64ee55802b5ec04e658c6a0` at
  <https://github.com/SagerNet/sing-box/tree/v1.14.9>.
- GPL license text: [`GPL-3.0.txt`](GPL-3.0.txt); upstream license notice:
  [`SAGER.NET-SING-BOX-GPL-3.0.txt`](SAGER.NET-SING-BOX-GPL-3.0.txt).
- Bpak VPN application/build scripts: use the exact application commit that
  invokes the build. A matching v0.2.0 release tag and APK have not been
  verified in this workspace.

## Intended source-build procedure

The repository pins Go `1.26.0`, gomobile `v0.1.12`, and Android NDK
`28.0.13004108`. The build uses the Android shared tags from the pinned
upstream `cmd/internal/build_libbox/main.go` plus the project-specific
`with_grpc` tag, required by the pinned core's gRPC transport. The tag list is
in `tools/build-libbox.sh`; the GitHub composite action calls that same script.

On a Linux host with those tools and the Android SDK installed, the intended
commands are:

```sh
tools/build-libbox.sh
./gradlew --no-daemon :app:assembleRelease
```

The script verifies the upstream Git commit before invoking `gomobile bind`
and copies its output to `app/libs/libbox.aar`. This procedure is configured
but has not yet been successfully executed for this branch. A future release
that distributes the generated AAR must also publish the exact corresponding
application source, build scripts, pins, and applicable license materials for
the source/build that produced its APK.

Bpak VPN's original application source remains Apache-2.0-licensed (see the
root `LICENSE`). Distribution of an APK that links libbox would be subject to
the applicable GPL-3.0 terms; read the full license and source before
redistributing or modifying it. This notice is a source pointer, not legal
advice.
