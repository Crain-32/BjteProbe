package dev.crain.bjteprobe.code.input;

/** A {@code META-INF/maven/<group>/<artifact>/pom.properties} found inside an archive. */
public record PomCoordinates(String groupId, String artifactId, String version, String path) implements Comparable<PomCoordinates> {
    public String coordinates() {
        return groupId + ":" + artifactId + ":" + version;
    }

    @Override
    public int compareTo(PomCoordinates other) {
        return path.compareTo(other.path);
    }
}
