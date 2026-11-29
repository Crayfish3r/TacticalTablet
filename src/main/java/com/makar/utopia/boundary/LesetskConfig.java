package com.makar.utopia.boundary;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.makar.utopia.Utopia;
import com.makar.utopia.network.MapNetwork;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

record LesetskConfig(ResourceLocation dimension, Polygon perimeter, Polygon hill, Polygon port,
                     Map<MapDistrict, Polygon> districts, ReturnPoint returnPoint, List<BlockPos> portLootSpots) {
    static final String FILE_NAME = "utopia-lesetsk.json";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_CONFIG_BYTES = 64 * 1024;
    private static final String DEFAULT_RESOURCE = "/defaults/utopia/lesetsk.json";
    private static final String PREVIOUS_RESOURCE = "/defaults/utopia/lesetsk-7038588.json";
    private static final List<Polygon.Point> LEGACY_PERIMETER = List.of(
            new Polygon.Point(-532, 189), new Polygon.Point(82, 368), new Polygon.Point(396, 407),
            new Polygon.Point(370, -509), new Polygon.Point(-592, -486));

    record ReturnPoint(double x, Double y, double z) { }

    static LesetskConfig load(Path serverConfigDirectory) {
        Path file = serverConfigDirectory.resolve(FILE_NAME);
        try {
            if (Files.notExists(file)) createDefault(file);
            try (InputStream input = Files.newInputStream(file)) {
                byte[] data = input.readNBytes(MAX_CONFIG_BYTES + 1);
                if (data.length > MAX_CONFIG_BYTES) throw new IllegalArgumentException("Configuration exceeds 64 KiB");
                return parse(parseJson(data), file);
            }
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Cannot load Utopia city configuration " + file + ": "
                    + exception.getMessage(), exception);
        }
    }

    private static void createDefault(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        byte[] defaults = readBundled(DEFAULT_RESOURCE);
        Path temp = Files.createTempFile(file.getParent(), FILE_NAME, ".tmp");
        try {
            Files.write(temp, defaults);
            Files.move(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static byte[] readBundled(String resource) throws IOException {
        try (InputStream defaults = Utopia.class.getResourceAsStream(resource)) {
            if (defaults == null) throw new IOException("Missing resource " + resource);
            return defaults.readAllBytes();
        }
    }

    private static JsonObject parseJson(byte[] data) {
        return JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static LesetskConfig parse(JsonObject json, Path file) throws IOException {
        JsonElement dimensionValue = json.get("dimension");
        if (dimensionValue == null || !dimensionValue.isJsonPrimitive()
                || !dimensionValue.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("dimension must be a resource ID");
        }
        String dimensionName = dimensionValue.getAsString();
        ResourceLocation dimension = dimensionName.length() <= MapNetwork.MAX_DIMENSION_LENGTH
                ? ResourceLocation.tryParse(dimensionName) : null;
        if (dimension == null || dimension.getPath().isEmpty()
                || dimension.toString().length() > MapNetwork.MAX_DIMENSION_LENGTH) {
            throw new IllegalArgumentException("Invalid dimension: " + dimensionName);
        }

        JsonObject defaults = parseJson(readBundled(DEFAULT_RESOURCE));
        JsonObject previous = parseJson(readBundled(PREVIOUS_RESOURCE));
        Polygon perimeter = readPolygon(json, "perimeter");
        Polygon hill = readPolygon(json, "hill");
        Polygon explicitPort = json.has("port") ? readPolygon(json, "port") : null;
        var districts = readDistricts(json);
        var previousStock = new EnumMap<MapDistrict, Polygon>(MapDistrict.class);
        for (var entry : readDistricts(previous).entrySet()) {
            Polygon configured = districts.get(entry.getKey());
            if (configured != null && sameLoop(configured, entry.getValue().vertices())) {
                previousStock.put(entry.getKey(), districts.remove(entry.getKey()));
            }
        }
        JsonArray fallback = json.getAsJsonArray("returnPoint");
        if (fallback == null || fallback.size() < 2 || fallback.size() > 3) {
            throw new IllegalArgumentException("returnPoint must be [X, Z] or [X, Y, Z]");
        }
        double x = number(fallback.get(0));
        double z = number(fallback.get(fallback.size() - 1));
        Double y = fallback.size() == 3 ? number(fallback.get(1)) : null;
        ReturnPoint returnPoint = new ReturnPoint(x, y, z);
        List<BlockPos> lootSpots = readLootSpots(json);
        Polygon previousPort = readPolygon(previous, "port");
        boolean defaultDimension = dimension.toString().equals(defaults.get("dimension").getAsString());

        if (sameLoop(perimeter, LEGACY_PERIMETER) || sameLoop(perimeter, readPolygon(previous, "perimeter").vertices())) {
            Polygon replacement = readPolygon(defaults, "perimeter");
            String excluded = excludedSetting(replacement, returnPoint, hill, explicitPort, districts);
            if (excluded == null) {
                perimeter = replacement;
            } else {
                LOGGER.warn("Keeping the previous perimeter in {} because the new perimeter excludes '{}'", file, excluded);
            }
        }
        if (!perimeter.contains(x, z)) throw new IllegalArgumentException("returnPoint must be inside perimeter");
        if (sameLoop(hill, readPolygon(previous, "hill").vertices())) {
            Polygon replacement = readPolygon(defaults, "hill");
            Polygon other = explicitPort != null ? explicitPort : defaultDimension ? previousPort : null;
            String problem = replacementProblem(replacement, perimeter, other, "port", districts);
            if (problem == null) hill = replacement;
            else LOGGER.warn("Keeping the previous zone 'hill' in {}: the new polygon {}", file, problem);
        }
        if (!perimeter.encloses(hill)) throw new IllegalArgumentException("hill must be entirely inside perimeter");
        Polygon port = resolvePort(explicitPort, previousPort, defaults, defaultDimension, perimeter, hill,
                districts, lootSpots, file);
        BlockPos outsidePort = outsidePort(port, lootSpots);
        if (outsidePort != null) {
            throw new IllegalArgumentException("portLootSpots position must be inside port: " + outsidePort.toShortString());
        }
        validateAndAddDistricts(districts, previousStock, defaults, file, perimeter, hill, port);
        return new LesetskConfig(dimension, perimeter, hill, port, Map.copyOf(districts), returnPoint, lootSpots);
    }

    private static String excludedSetting(Polygon perimeter, ReturnPoint point, Polygon hill, Polygon port,
                                          Map<MapDistrict, Polygon> districts) {
        if (!perimeter.contains(point.x(), point.z())) return "returnPoint";
        if (!perimeter.encloses(hill)) return "hill";
        if (port != null && !perimeter.encloses(port)) return "port";
        for (var entry : districts.entrySet()) {
            if (!perimeter.encloses(entry.getValue())) return "zones." + entry.getKey().id();
        }
        return null;
    }

    private static boolean sameLoop(Polygon polygon, List<Polygon.Point> reference) {
        List<Polygon.Point> points = polygon.vertices();
        int count = reference.size();
        if (points.size() != count) return false;
        int first = points.indexOf(reference.get(0));
        if (first < 0) return false;
        boolean forward = true;
        boolean backward = true;
        for (int i = 1; i < count; i++) {
            forward &= points.get((first + i) % count).equals(reference.get(i));
            backward &= points.get(Math.floorMod(first - i, count)).equals(reference.get(i));
        }
        return forward || backward;
    }

    private static Polygon resolvePort(Polygon explicitPort, Polygon previous, JsonObject defaults,
                                       boolean defaultDimension, Polygon perimeter, Polygon hill,
                                       Map<MapDistrict, Polygon> districts, List<BlockPos> lootSpots, Path file) {
        if (explicitPort != null && !sameLoop(explicitPort, previous.vertices())) {
            if (!perimeter.encloses(explicitPort)) throw new IllegalArgumentException("port must be entirely inside perimeter");
            if (hill.intersects(explicitPort)) throw new IllegalArgumentException("port must not touch or overlap hill");
            return explicitPort;
        }
        if (explicitPort == null && !defaultDimension) {
            LOGGER.warn("Port is disabled in {}: set a 'port' polygon for the configured dimension", file);
            return null;
        }

        Polygon replacement = readPolygon(defaults, "port");
        String problem = replacementProblem(replacement, perimeter, hill, "hill", districts);
        BlockPos outsideReplacement = outsidePort(replacement, lootSpots);
        if (problem == null && outsideReplacement == null) return replacement;
        if (problem == null) problem = "excludes portLootSpots position " + outsideReplacement.toShortString();
        if (explicitPort != null) {
            if (!perimeter.encloses(explicitPort)) throw new IllegalArgumentException("port must be entirely inside perimeter");
            if (hill.intersects(explicitPort)) throw new IllegalArgumentException("port must not touch or overlap hill");
            LOGGER.warn("Keeping the previous zone 'port' in {}: the new polygon {}", file, problem);
            return explicitPort;
        }
        if (replacementProblem(previous, perimeter, hill, "hill", districts) == null
                && outsidePort(previous, lootSpots) == null) {
            LOGGER.warn("Keeping the previous zone 'port' in {}: the new polygon {}", file, problem);
            return previous;
        }
        LOGGER.warn("Port is disabled in {}: the new polygon {}", file, problem);
        return null;
    }

    private static String replacementProblem(Polygon replacement, Polygon perimeter, Polygon other, String otherId,
                                             Map<MapDistrict, Polygon> districts) {
        if (!perimeter.encloses(replacement)) return "extends outside perimeter";
        if (other != null && replacement.intersects(other)) return "touches or overlaps " + otherId;
        for (var entry : districts.entrySet()) {
            if (replacement.intersects(entry.getValue())) return "touches or overlaps " + entry.getKey().id();
        }
        return null;
    }

    private static BlockPos outsidePort(Polygon port, List<BlockPos> lootSpots) {
        for (BlockPos spot : lootSpots) {
            if (port == null || !port.contains(spot.getX(), spot.getZ())) return spot;
        }
        return null;
    }

    private static EnumMap<MapDistrict, Polygon> readDistricts(JsonObject json) {
        var districts = new EnumMap<MapDistrict, Polygon>(MapDistrict.class);
        JsonElement zones = json.get("zones");
        if (zones == null) return districts;
        if (!zones.isJsonObject()) throw new IllegalArgumentException("zones must be an object keyed by district ID");
        JsonObject object = zones.getAsJsonObject();
        for (String id : object.keySet()) {
            districts.put(MapDistrict.fromId(id), readPolygon(object, id));
        }
        return districts;
    }

    private static void validateAndAddDistricts(EnumMap<MapDistrict, Polygon> districts,
                                                Map<MapDistrict, Polygon> previousStock, JsonObject defaults,
                                                Path file, Polygon perimeter, Polygon hill, Polygon port) {
        for (var entry : districts.entrySet()) {
            String problem = districtProblem(entry.getKey(), entry.getValue(), perimeter, hill, port, districts);
            if (problem != null) throw new IllegalArgumentException("zones." + entry.getKey().id() + " " + problem);
        }
        for (var entry : readDistricts(defaults).entrySet()) {
            MapDistrict id = entry.getKey();
            if (districts.containsKey(id)) continue;
            Polygon polygon = entry.getValue();
            String problem = districtProblem(id, polygon, perimeter, hill, port, districts);
            if (problem == null) {
                districts.put(id, polygon);
            } else {
                Polygon previous = previousStock.get(id);
                if (previous != null && districtProblem(id, previous, perimeter, hill, port, districts) == null) {
                    districts.put(id, previous);
                    LOGGER.warn("Keeping the previous zone '{}' in {}: the new polygon {}", id.id(), file, problem);
                } else {
                    LOGGER.warn("Skipping default zone '{}' in {}: {}", id.id(), file, problem);
                }
            }
        }
    }

    private static String districtProblem(MapDistrict id, Polygon polygon, Polygon perimeter, Polygon hill, Polygon port,
                                          Map<MapDistrict, Polygon> districts) {
        if (!perimeter.encloses(polygon)) return "extends outside perimeter";
        if (hill.intersects(polygon)) return "touches or overlaps hill";
        if (port != null && port.intersects(polygon)) return "touches or overlaps port";
        for (var other : districts.entrySet()) {
            if (id != other.getKey() && polygon.intersects(other.getValue())) {
                return "touches or overlaps " + other.getKey().id();
            }
        }
        return null;
    }

    private static List<BlockPos> readLootSpots(JsonObject json) {
        if (!json.has("portLootSpots")) return List.of();
        JsonElement element = json.get("portLootSpots");
        if (!element.isJsonArray()) throw new IllegalArgumentException("portLootSpots must be an array");
        var positions = new LinkedHashSet<BlockPos>();
        for (JsonElement entry : element.getAsJsonArray()) {
            if (!entry.isJsonArray() || entry.getAsJsonArray().size() != 3) {
                throw new IllegalArgumentException("portLootSpots entries must be [X, Y, Z]");
            }
            JsonArray coordinates = entry.getAsJsonArray();
            BlockPos pos = new BlockPos(blockCoordinate(coordinates.get(0)), blockCoordinate(coordinates.get(1)),
                    blockCoordinate(coordinates.get(2)));
            if (!positions.add(pos)) {
                throw new IllegalArgumentException("Duplicate portLootSpots position: " + pos.toShortString());
            }
        }
        return List.copyOf(positions);
    }

    private static int blockCoordinate(JsonElement element) {
        double coordinate = number(element);
        if (coordinate != Math.rint(coordinate) || coordinate < Integer.MIN_VALUE || coordinate > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("portLootSpots coordinates must be integers");
        }
        return (int) coordinate;
    }

    private static Polygon readPolygon(JsonObject json, String key) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonArray()) {
            throw new IllegalArgumentException(key + " must be an array of [X, Z] vertices");
        }
        JsonArray vertices = value.getAsJsonArray();
        if (vertices.size() < 3 || vertices.size() > Polygon.MAX_VERTICES) {
            throw new IllegalArgumentException(key + " must have 3 to " + Polygon.MAX_VERTICES + " vertices");
        }
        try {
            List<Polygon.Point> points = new ArrayList<>(vertices.size());
            for (JsonElement vertex : vertices) {
                JsonArray pair = vertex.getAsJsonArray();
                if (pair.size() != 2) throw new IllegalArgumentException("Expected a vertex in [X, Z] format");
                points.add(new Polygon.Point(number(pair.get(0)), number(pair.get(1))));
            }
            return new Polygon(points);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException(key + ": " + exception.getMessage(), exception);
        }
    }

    private static double number(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Coordinates must be JSON numbers");
        }
        double number = value.getAsDouble();
        if (!Double.isFinite(number)) throw new IllegalArgumentException("Coordinates must be finite");
        return number;
    }
}
