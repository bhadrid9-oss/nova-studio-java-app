package app.novastudio.models;

/** A snapshot of the machine Nova Studio is running on. */
public record HardwareInfo(
        long totalRamMb,
        long availableRamMb,
        int cores,
        String cpuModel,
        String gpuName,
        long gpuVramMb,
        double load1m,
        double load5m
) {
    public boolean hasGpu() {
        return gpuName != null && !gpuName.isBlank() && !gpuName.equalsIgnoreCase("none");
    }

    public String summary() {
        return cores + " cores · " + totalRamMb / 1024 + " GB RAM · "
                + (hasGpu() ? gpuName + " (" + gpuVramMb + " MB VRAM)" : "CPU only");
    }
}
