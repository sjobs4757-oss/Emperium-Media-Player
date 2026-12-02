# Third-party components

This mod bundles **MCEF Modern** (version 0.3.3+mc1.21.11.jcef146.0.10) as a
nested jar, so web pages work without installing it separately.

- MCEF Modern, by DimasKama: GNU Lesser General Public License v2.1
  (`licenses/MCEF-Modern-LGPL-2.1.txt`).
  Source: https://github.com/DimasKama/mcef-modern
- Inside it, JCEF (Java Chromium Embedded Framework): BSD 3-Clause
  (`licenses/JCEF-BSD-3-Clause.txt`). Source: https://github.com/chromiumembedded/java-cef
- Inside it, jcefmaven: Apache License 2.0 (`licenses/jcefmaven-Apache-2.0.txt`).
  Source: https://github.com/jcefmaven/jcefmaven

**Using a different MCEF Modern:** put another MCEF Modern jar in your `mods`
folder. Fabric loads the newest version it finds, so yours replaces the bundled
one; nothing in this mod needs to change.

Chromium itself is not part of this jar. MCEF Modern downloads it (with its own
licenses) the first time a web page opens.
