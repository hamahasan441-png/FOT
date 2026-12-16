package com.fot.core.model

/**
 * Every FOT screen renders one of these explicit states (P1 D03 §3.4.2, D07 UXS-009).
 * Loading never shows zeros as real values. Stale and offline values keep their as-of label.
 */
enum class FotDataState(val label: String) {
    LOADING("Loading"),
    CONTENT("Content"),
    EMPTY("Empty"),
    ERROR("Error"),
    OFFLINE("Offline"),
    STALE("Stale data"),
    UNAVAILABLE("Unavailable"),
}
