package org.legstar.cobol.bean.generator;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.legstar.cobol.converter.MainframeMapper;
import org.legstar.cobol.model.Copybook;

import static org.junit.jupiter.api.Assertions.*;

class GeneratedRedefinesTest {
    private static URLClassLoader loader;
    private static Class<?> records;

    @BeforeAll
    static void compileRecords(@TempDir Path directory) throws Exception {
        var config = new CobolBeanGeneratorConfig().setPackageNamePrefix("legstar.samples");
        String baseClasses = Path.of(Copybook.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        var args = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "javac").toString(), "-classpath", baseClasses, "-d", directory.toString()));
        for (String id : List.of("03", "06", "07")) {
            String name = "RDEF" + id;
            Path source = directory.resolve("Rdef" + id + "Record.java");
            try (var reader = Files.newBufferedReader(Path.of("src/test/copybook", name));
                 var writer = Files.newBufferedWriter(source)) {
                new CobolBeanGenerator(config).generate(name, reader, writer);
            }
            args.add(source.toString());
        }
        args.add("src/test/resources/integration/GeneratedRecords.java");
        assertEquals(0, new ProcessBuilder(args).inheritIO().start().waitFor());
        loader = new URLClassLoader(new URL[]{directory.toUri().toURL()}, GeneratedRedefinesTest.class.getClassLoader());
        records = loader.loadClass("integration.GeneratedRecords");
    }

    @AfterAll
    static void closeLoader() throws Exception {
        if (loader != null) loader.close();
    }

    private byte[] encode(String factory) throws Exception {
        return new MainframeMapper().encode((Copybook) records.getMethod(factory).invoke(null));
    }

    @Test void writesOnlyTheActiveFinalBranchToContainer() throws Exception {
        assertEquals("00010023538f", HexFormat.of().formatHex(encode("shortPackedBranch")));
    }

    @Test void defaultsEmptyChoiceToFirstGroup() throws Exception {
        assertEquals("0000" + "40".repeat(10), HexFormat.of().formatHex(encode("emptyChoiceWithGroupFirst")));
    }

    @Test void writesSelectedOccursGroup() throws Exception {
        assertEquals("f0f0f1c1" + "40".repeat(17) + "c2" + "40".repeat(4),
                HexFormat.of().formatHex(encode("occursBranch")));
    }

    @Test void reportsAmbiguousOccurrenceWithIndex() {
        var e = assertThrows(IllegalArgumentException.class, () -> encode("ambiguousSecondOccurrence"));
        assertTrue(e.getMessage().contains("comStruct[1].comAlt1Choice"), e::getMessage);
        assertTrue(e.getMessage().contains("multiple active REDEFINES"), e::getMessage);
    }
}
