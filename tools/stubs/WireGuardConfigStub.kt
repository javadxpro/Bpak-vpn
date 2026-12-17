// Local type-check stubs only. The real implementation is the pinned Maven AAR.
package com.wireguard.config

import java.io.BufferedReader
import java.io.InputStream
import java.net.InetAddress
import java.util.Optional

class Config {
    val peers: List<Peer> get() = emptyList()
    fun getInterface(): Interface = Interface()
    fun toWgUserspaceString(): String = ""
    companion object {
        fun parse(stream: InputStream): Config = Config()
        fun parse(reader: BufferedReader): Config = Config()
    }
    class Builder {
        fun setInterface(interfaze: Interface): Builder = this
        fun addPeers(peers: Collection<Peer>): Builder = this
        fun addPeer(peer: Peer): Builder = this
        fun build(): Config = Config()
    }
}

class Interface {
    val addresses: Set<InetNetwork> get() = emptySet()
    val dnsServers: Set<InetAddress> get() = emptySet()
    val dnsSearchDomains: Set<String> get() = emptySet()
    val keyPair: KeyPair get() = KeyPair()
    val listenPort: Optional<Int> get() = Optional.empty()
    val mtu: Optional<Int> get() = Optional.empty()
    class Builder {
        fun addAddresses(addresses: Collection<InetNetwork>): Builder = this
        fun addDnsServers(servers: Collection<InetAddress>): Builder = this
        fun addDnsSearchDomains(domains: Collection<String>): Builder = this
        fun setKeyPair(keyPair: KeyPair): Builder = this
        fun setListenPort(port: Int): Builder = this
        fun setMtu(mtu: Int): Builder = this
        fun includeApplication(pkg: String): Builder = this
        fun includeApplications(pkgs: Collection<String>): Builder = this
        fun excludeApplication(pkg: String): Builder = this
        fun excludeApplications(pkgs: Collection<String>): Builder = this
        fun build(): Interface = Interface()
    }
}

class InetNetwork
class KeyPair
class Peer
class BadConfigException : Exception()
