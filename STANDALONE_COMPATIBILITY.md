# Legacy JAXB compatibility

`winrm4j-standalone` is an opt-in distribution for applications that must keep
JAXB 2 on their main class path. It embeds the normal `winrm4j` and
`winrm4j-powershell` APIs, then relocates its Jakarta JAXB API and
implementation classes used by CXF 4. Your Java imports and `WinRmTool` usage
remain unchanged.

Use it when an application has dependencies such as:

```text
org.glassfish.jaxb:jaxb-runtime:2.3.5
jakarta.xml.bind:jakarta.xml.bind-api:2.3.3
```

The version 2.3.3 artifact still provides `javax.xml.bind` classes. Maven can
select only one version of that artifact, while the Jakarta WinRM4J client
needs the incompatible `jakarta.xml.bind` API 4. The standalone artifact keeps
the JAXB 4 implementation private, so both worlds can load together.

Add only this WinRM4J dependency to the application:

```xml
<dependency>
  <groupId>io.cloudsoft.windows</groupId>
  <artifactId>winrm4j-standalone</artifactId>
  <version>0.13.0.HCL-SNAPSHOT</version>
</dependency>
```

Do not also add `winrm4j`, `winrm4j-client`, or `winrm4j-powershell`. The
standalone JAR already contains those classes and their required runtime
dependencies.

This artifact isolates the JAXB implementation conflict. If the application
also runs an incompatible Apache CXF version, resolve that separately before
using a custom CXF `Bus` with `WinRmClientContext`.

The regression test runs the shaded JAR in an isolated class loader alongside
JAXB runtime 2.3.5, TXW2 2.3.5, JAXB API 2.3.3, and JAXB core 4.0.7. It
initializes a `WinRmClient` through CXF and all four generated WS-Man JAXB
object factories.
