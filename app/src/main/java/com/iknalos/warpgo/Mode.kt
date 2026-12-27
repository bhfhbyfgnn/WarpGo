package com.iknalos.warpgo

/** The ways WarpGo can reach Cloudflare. [id] is also what the Go core reports in Stats(). */
enum class Mode(
    val id: String,
    val label: String,
    val wgPort: Int = 0,
    val http2: Boolean = false,
    val endpoint: String = "",
) {
    WG_4500("wireguard-4500", "WireGuard · 端口 4500", wgPort = 4500),
    WG_2408("wireguard-2408", "WireGuard · 端口 2408", wgPort = 2408),
    WG_500("wireguard-500", "WireGuard · 端口 500", wgPort = 500),
    WG_1701("wireguard-1701", "WireGuard · 端口 1701", wgPort = 1701),

    N_192_1("node-192-1", "节点 162.159.192.1", wgPort = 2408, endpoint = "162.159.192.1"),
    N_193_1("node-193-1", "节点 162.159.193.1", wgPort = 2408, endpoint = "162.159.193.1"),
    N_195_1("node-195-1", "节点 162.159.195.1", wgPort = 2408, endpoint = "162.159.195.1"),
    N_204_1("node-204-1", "节点 162.159.204.1", wgPort = 2408, endpoint = "162.159.204.1"),
    N_96_1("node-96-1", "节点 188.114.96.1", wgPort = 2408, endpoint = "188.114.96.1"),
    N_97_1("node-97-1", "节点 188.114.97.1", wgPort = 2408, endpoint = "188.114.97.1"),
    N_98_1("node-98-1", "节点 188.114.98.1", wgPort = 2408, endpoint = "188.114.98.1"),
    N_99_1("node-99-1", "节点 188.114.99.1", wgPort = 2408, endpoint = "188.114.99.1"),
    N_192_1_P("node-192-1-1701", "节点 162.159.192.1 : 1701", wgPort = 1701, endpoint = "162.159.192.1"),
    N_193_1_P("node-193-1-1701", "节点 162.159.193.1 : 1701", wgPort = 1701, endpoint = "162.159.193.1"),
    N_195_1_P("node-195-1-1701", "节点 162.159.195.1 : 1701", wgPort = 1701, endpoint = "162.159.195.1"),
    N_204_1_P("node-204-1-1701", "节点 162.159.204.1 : 1701", wgPort = 1701, endpoint = "162.159.204.1"),
    N_96_1_P("node-96-1-1701", "节点 188.114.96.1 : 1701", wgPort = 1701, endpoint = "188.114.96.1"),
    N_97_1_P("node-97-1-1701", "节点 188.114.97.1 : 1701", wgPort = 1701, endpoint = "188.114.97.1"),
    N_98_1_P("node-98-1-1701", "节点 188.114.98.1 : 1701", wgPort = 1701, endpoint = "188.114.98.1"),
    N_99_1_P("node-99-1-1701", "节点 188.114.99.1 : 1701", wgPort = 1701, endpoint = "188.114.99.1"),

    CUSTOM_2408("custom-2408", "自定义节点", wgPort = 2408),
    CUSTOM_4500("custom-4500", "自定义节点", wgPort = 4500),
    CUSTOM_500("custom-500", "自定义节点", wgPort = 500),
    CUSTOM_1701("custom-1701", "自定义节点", wgPort = 1701),

    MASQUE_H3("masque-h3", "MASQUE · HTTP/3"),
    MASQUE_H2("masque-h2", "MASQUE · HTTP/2", http2 = true);

    val isMasque get() = wgPort == 0
    val isCustom get() = id.startsWith("custom-")

    companion object {
        fun fromId(id: String?): Mode? = entries.firstOrNull { it.id == id }

        fun autoOrder(remembered: Mode?): List<Mode> {
            val base = listOf(
                WG_4500, WG_2408, WG_500, WG_1701,
                N_192_1, N_193_1, N_195_1, N_204_1,
                N_96_1, N_97_1, N_98_1, N_99_1,
                MASQUE_H3, MASQUE_H2,
            )
            return if (remembered == null) base else listOf(remembered) + (base - remembered)
        }
    }
}
