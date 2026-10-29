package dev.trackforge.player.core.settings

/** Presentation-only grouping: stored keys, sections and their consumers remain compatible. */
enum class SettingsGroup(val title: String, val summary: String, val sections: List<SettingsSection>) {
    LIBRARY("Music library", "Folders, scanning, song information, lyrics and search", listOf(
        SettingsSection.LIBRARY, SettingsSection.METADATA, SettingsSection.SEARCH)),
    PLAYBACK("Playback & sound", "Queue, transitions, audio output, equalizer and reverb", listOf(
        SettingsSection.PLAYBACK, SettingsSection.AUDIO, SettingsSection.EQ_REVERB)),
    PRACTICE("Practice & mixing", "Loops, tempo, pitch, instrumentals and stems", listOf(
        SettingsSection.PRACTICE, SettingsSection.VARIANTS)),
    APPEARANCE("Appearance & controls", "Theme, library views, player controls and widgets", listOf(
        SettingsSection.INTERFACE, SettingsSection.VISUALIZER)),
    DEVICES("Devices & connections", "Headsets, Bluetooth and device-specific behavior", listOf(
        SettingsSection.DEVICES)),
    PRIVACY("Privacy & history", "Private folders, authentication and listening history", listOf(
        SettingsSection.PRIVACY, SettingsSection.STATS)),
    MAINTENANCE("Backup & maintenance", "Backup availability, caches and troubleshooting", listOf(
        SettingsSection.BACKUP, SettingsSection.ADVANCED)),
}