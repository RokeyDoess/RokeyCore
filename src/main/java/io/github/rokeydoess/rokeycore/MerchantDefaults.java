package io.github.rokeydoess.rokeycore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Seed fresh installations and upgrade only the unchanged three-offer demonstration. */
final class MerchantDefaults {
    static final List<String> LISTS = List.of("junk", "building_blocks", "tools", "armor", "food");

    private MerchantDefaults() {}

    static void prepare(Path root) throws IOException {
        Path directory = root.resolve("stock-lists");
        Path settings = root.resolve("merchants.yml");
        boolean fresh = !Files.exists(settings, LinkOption.NOFOLLOW_LINKS);
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS) || (fresh && empty(directory))) {
            install(directory, LISTS);
            if (fresh) Files.writeString(settings, resource("merchants.yml"), StandardOpenOption.CREATE_NEW);
            return;
        }
        if (fresh) {
            // A custom catalog may not contain any of the bundled list IDs.
            var fallback = resource("legacy/merchants.yml").replace("offer-count: 3", "offer-count: 1");
            Files.writeString(settings, fallback, StandardOpenOption.CREATE_NEW);
            return;
        }
        if (!matches(settings, "legacy/merchants.yml") || !matches(directory.resolve("general.yml"), "legacy/general.yml"))
            return;
        try (var paths = Files.list(directory)) {
            if (paths.anyMatch(p -> p.toString().endsWith(".yml") && !p.getFileName().toString().equals("general.yml"))) return;
        }
        install(directory, LISTS);
        // Keep the original list available to the editor. It has no quota in the new layout.
        Settings.save(settings, resource("merchants.yml"));
    }

    private static boolean empty(Path directory) throws IOException {
        try (var paths = Files.list(directory)) {
            return paths.noneMatch(path -> path.toString().endsWith(".yml"));
        }
    }

    private static boolean matches(Path file, String name) throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                && Files.readString(file).replace("\r\n", "\n").equals(resource(name).replace("\r\n", "\n"));
    }

    static List<String> missing(Path directory) {
        return LISTS.stream().filter(id -> !Files.exists(directory.resolve(id + ".yml"), LinkOption.NOFOLLOW_LINKS)).toList();
    }

    static void install(Path directory, List<String> missing) throws IOException {
        Files.createDirectories(directory);
        if (Files.isSymbolicLink(directory)) throw new IOException("Stock directory must be a regular directory.");
        for (String id : missing) {
            String name = MerchantStock.identifier(id) + ".yml";
            Files.writeString(directory.resolve(name), resource("stock-lists/" + name), StandardOpenOption.CREATE_NEW);
        }
    }

    private static String resource(String name) throws IOException {
        try (var stream = MerchantDefaults.class.getResourceAsStream("/" + name)) {
            if (stream == null) throw new IOException("Missing merchant resource: " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
