# Offline license texts

AboutLibraries matches the local license JSON by SPDX identifier. Pin the
license bodies here so GitHub and F-Droid do not fetch them at build time.
These are the displayed SPDX license texts for
[Apache-2.0](https://spdx.org/licenses/Apache-2.0.html),
[BSD-3-Clause](https://spdx.org/licenses/BSD-3-Clause.html), and
[MIT](https://spdx.org/licenses/MIT.html). They supplement, not replace, any
dependency-specific copyright or NOTICE files shipped with the app.

The BSD-3-Clause entry renders the generic clauses without the SPDX matching
markup. Its first line points readers to the individual copyright notices
rather than inventing a copyright holder for a shared license entry.

The hand-authored entries in `libraries/` attribute the native components
that Gradle cannot discover. The [bundled native notices](../../third_party/npu/README.md)
retain the upstream license files.
