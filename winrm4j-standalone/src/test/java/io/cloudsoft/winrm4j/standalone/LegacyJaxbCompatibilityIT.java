package io.cloudsoft.winrm4j.standalone;

import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.testng.annotations.Test;

public class LegacyJaxbCompatibilityIT {

    @Test
    public void createsJakartaContextAlongsideLegacyJaxbRuntime() throws Exception {
        Path standaloneJar = Path.of(System.getProperty("standalone.jar"));
        Path legacyJaxbDirectory = Path.of(System.getProperty("legacy.jaxb.directory"));

        assertTrue(Files.isRegularFile(standaloneJar), "shaded standalone JAR must exist");
        assertTrue(Files.isDirectory(legacyJaxbDirectory), "legacy JAXB test graph must exist");

        List<URL> classPath = new ArrayList<>();
        classPath.add(standaloneJar.toUri().toURL());
        try (Stream<Path> files = Files.list(legacyJaxbDirectory)) {
            files.filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .forEach(path -> {
                        try {
                            classPath.add(path.toUri().toURL());
                        } catch (Exception e) {
                            throw new IllegalStateException("Cannot add legacy JAXB JAR to isolated class path", e);
                        }
                    });
        }

        try (URLClassLoader loader = new URLClassLoader(classPath.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            assertNotNull(Class.forName("com.sun.xml.bind.v2.runtime.IllegalAnnotationsException", false, loader),
                    "legacy JAXB 2 runtime must be present");
            assertNotNull(Class.forName("org.apache.cxf.Bus", false, loader),
                    "legacy CXF 3 must be present");

            ClassLoader originalContextLoader = Thread.currentThread().getContextClassLoader();
            try {
                Thread.currentThread().setContextClassLoader(loader);
                Object client = createWinRmClient(loader);
                assertNotNull(Class.forName("io.cloudsoft.winrm4j.internal.cxf.Bus", true, loader),
                        "standalone client must use its relocated CXF implementation");
                Class<?> jaxbContext = Class.forName("io.cloudsoft.winrm4j.internal.jakarta.xml.bind.JAXBContext", true, loader);
                Class<?>[] factories = {
                        Class.forName("io.cloudsoft.winrm4j.client.wsman.ObjectFactory", true, loader),
                        Class.forName("io.cloudsoft.winrm4j.client.enumeration.ObjectFactory", true, loader),
                        Class.forName("io.cloudsoft.winrm4j.client.transfer.ObjectFactory", true, loader),
                        Class.forName("io.cloudsoft.winrm4j.client.shell.ObjectFactory", true, loader)
                };

                Object context = jaxbContext.getMethod("newInstance", Class[].class).invoke(null, (Object) factories);
                assertTrue(context.getClass().getName().startsWith("io.cloudsoft.winrm4j.internal.jaxb."),
                        "JAXB context must come from the relocated implementation");
                client.getClass().getMethod("close").invoke(client);
            } catch (InvocationTargetException e) {
                throw new AssertionError("Shaded Jakarta JAXB context must initialize beside legacy JAXB 2", e.getCause());
            } finally {
                Thread.currentThread().setContextClassLoader(originalContextLoader);
            }
        }
    }

    private Object createWinRmClient(ClassLoader loader) throws Exception {
        Class<?> clientType = Class.forName("io.cloudsoft.winrm4j.client.WinRmClient", true, loader);
        Object builder = clientType.getMethod("builder", String.class)
                .invoke(null, "http://127.0.0.1:5985/wsman");
        builder.getClass().getMethod("credentials", String.class, String.class, String.class)
                .invoke(builder, "WORKGROUP", "winrm4j-test", "not-used");
        try {
            return builder.getClass().getMethod("build").invoke(builder);
        } catch (InvocationTargetException e) {
            throw new AssertionError("Shaded WinRM client must initialize beside legacy JAXB 2", e.getCause());
        }
    }
}
