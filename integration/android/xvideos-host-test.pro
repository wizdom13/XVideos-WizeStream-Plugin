# The separate test APK calls the host's real download-button policy directly.
# Keep its public entry points only in this isolated compatibility test host;
# its implementation and the rest of the release host remain optimizable.
-keep,allowoptimization class org.schabi.newpipe.download.DownloadSourcePolicy {
    public *;
}
