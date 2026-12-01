Legstar V3
==========
![Supported JVM Versions](https://img.shields.io/badge/JVM-17--25-green?logo=openjdk)
[![License](https://img.shields.io/github/license/legsem/legstar-v3)](https://www.apache.org/licenses/LICENSE-2.0)

This project provides a toolset for bidirectional conversion between COBOL data and Java beans for Caronte.

Cobol data, as it originates from mainframes, is binary. Legstar uses a cobol copybook (metadata describing the cobol data) to figure out how to convert that binary data into a format that is usable in the Java ecosystem.

Guides:
* [Convert cobol data to a java instance](docs/HOWTO-COBOL-TO-JAVA.md)
* [Convert a java instance to cobol data](docs/HOWTO-JAVA-TO-COBOL.md)

---
In the long term, legstar-v3 is meant to replace [legstar-core2](https://github.com/legsem/legstar-core2).

The major differences between legstar-v3 and legstar-core2 are:

* The legstar-v3 [copybook parser](https://legsem.github.io/legstar-v3/maven-docs/legstar-parser/site/legstar-parser/apidocs/org.legstar.cobol.parser/module-summary.html) is based on [CongoCC](https://github.com/congo-cc/congo-parser-generator) and has no runtime dependencies. legstar-core2 uses [Antlr3](https://github.com/antlr/antlr3) and requires the Antlr runtime.
* legstar-v3 does not use XML Schemas. Instead, it provides [java annotations for cobol](https://legsem.github.io/legstar-v3/maven-docs/legstar-base/site/legstar-base/apidocs/org.legstar.cobol.base/org/legstar/cobol/annotation/package-summary.html). These annotations are injected in generated java classes by [legstar-generator](https://legsem.github.io/legstar-v3/maven-docs/legstar-generator/site/legstar-generator/apidocs/org.legstar.cobol.generator/module-summary.html). The annotations are used at runtime by [legstar-converter](https://legsem.github.io/legstar-v3/maven-docs/legstar-converter/site/legstar-converter/apidocs/org.legstar.cobol.converter/module-summary.html).

---

Migrating from 3.0.1:
--------------------
If you have been using the previous 3.0.1 release, you will need to change the following:
* `CobolInputStream` has moved to the `org.legstar.cobol.io` package
* The method `convert` in `CobolBeanConverter` is renamed `toJava`
