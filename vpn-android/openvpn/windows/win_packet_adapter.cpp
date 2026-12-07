#define NUVIO_OVPN3_BUILD
#include "nuvio_openvpn3.h"

#include <array>
#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include <client/ovpncli.hpp>

#define OPENVPN_LOG(args) do {} while (false)
#define OPENVPN_LOG_NTNL(args) do {} while (false)
#define OPENVPN_LOG_STRING(args) do {} while (false)
#include <openvpn/tun/extern/config.hpp>

namespace {
namespace ov = openvpn;
namespace api = ov::ClientAPI;
constexpr size_t PROFILE_LIMIT = 1024 * 1024;
constexpr size_t PACKET_LIMIT = 65535;
constexpr size_t PENDING_LIMIT = 64;

bool l3_packet(const uint8_t *packet, size_t size) {
    if (!packet || size == 0 || size > PACKET_LIMIT) return false;
    auto version = packet[0] >> 4;
    return (version == 4 && size >= 20) || (version == 6 && size >= 40);
}

bool load(const uint8_t *profile, size_t size, bool client_cert_optional, bool legacy_cbc, api::Config &cfg) {
    if (!profile || size == 0 || size > PROFILE_LIMIT) return false;
    cfg.content.assign(reinterpret_cast<const char *>(profile), size);
    cfg.content += "\nremote-cert-tls server\n";
    cfg.disableClientCert = client_cert_optional;
    cfg.enableNonPreferredDCAlgorithms = legacy_cbc;
    cfg.compressionMode = "asym";
    cfg.connTimeout = 25;
    cfg.clockTickMS = 500;
    cfg.tunPersist = false;
    cfg.dco = false;
    return true;
}

bool acceptable(const api::EvalConfig &config) {
    return !config.error && !config.vpnCa.empty() && !config.privateKeyPasswordRequired && config.staticChallenge.empty();
}

/** Records the negotiated config for the private IP stack. No platform network calls. */
struct Negotiated final : ov::TunBuilderBase {
    unsigned mtu = 1500;
    std::vector<std::string> addresses;
    std::vector<std::string> dns;

    bool tun_builder_set_remote_address(const std::string &, bool) override { return true; }
    bool tun_builder_set_layer(int layer) override { return layer == 3; }
    bool tun_builder_set_session_name(const std::string &) override { return true; }
    bool tun_builder_set_mtu(int value) override {
        if (value < 576 || value > 9000) return false;
        mtu = static_cast<unsigned>(value);
        return true;
    }
    bool tun_builder_add_address(const std::string &ip, int prefix, const std::string &, bool ipv6, bool) override {
        if (addresses.size() >= 8 || prefix < 0 || prefix > (ipv6 ? 128 : 32)) return false;
        addresses.push_back(ip + "/" + std::to_string(prefix));
        return true;
    }
    bool tun_builder_reroute_gw(bool, bool, unsigned) override { return true; }
    bool tun_builder_add_route(const std::string &, int, int, bool) override { return true; }
    bool tun_builder_exclude_route(const std::string &, int, int, bool) override { return true; }
    bool tun_builder_set_allow_family(int, bool allow) override {
        // Report unsupported family-specific policy instead of silently enabling it.
        family_incompatible |= !allow;
        return true;
    }
    bool tun_builder_set_allow_local_dns(bool) override { return true; }
    bool tun_builder_set_dns_options(const ov::DnsOptions &options) override {
        if (!options.search_domains.empty()) return false;
        dns.clear();
        for (const auto &[priority, server] : options.servers) {
            if (server.transport == ov::DnsServer::Transport::HTTPS ||
                server.transport == ov::DnsServer::Transport::TLS ||
                server.dnssec == ov::DnsServer::Security::Yes ||
                !server.domains.empty()) return false;
            for (const auto &endpoint : server.addresses) {
                if ((endpoint.port != 0 && endpoint.port != 53) || dns.size() >= 8) return false;
                dns.push_back(endpoint.address);
            }
        }
        return true;
    }
    bool publish(nuvio_ovpn3_callbacks &callbacks) const {
        if (addresses.empty() || dns.empty() || family_incompatible) return false;
        std::array<const char *, 8> a{}, d{};
        for (size_t i = 0; i < addresses.size(); ++i) a[i] = addresses[i].c_str();
        for (size_t i = 0; i < dns.size(); ++i) d[i] = dns[i].c_str();
        return callbacks.configure(callbacks.owner, a.data(), addresses.size(), d.data(), dns.size(), mtu) != 0;
    }
private:
    bool family_incompatible = false;
};

struct Link {
    openvpn_io::io_context &io;
    ov::TunClientParent &parent;
    std::atomic_size_t pending{0};
    std::atomic_bool live{true};

    Link(openvpn_io::io_context &io, ov::TunClientParent &parent) : io(io), parent(parent) {}
};

/** Thread-safe scheduling boundary. The core connection thread owns every
 * parent callback. Retire closes the gate while the io_context is still live. */
class Hub {
public:
    void enable(const std::shared_ptr<Link> &link) {
        std::lock_guard lock(mutex);
        if (active) active->live = false;
        active = link;
    }
    void retire(const std::shared_ptr<Link> &link) {
        std::lock_guard lock(mutex);
        link->live = false;
        if (active == link) active.reset();
    }
    void clear() {
        std::lock_guard lock(mutex);
        if (active) active->live = false;
        active.reset();
    }
    bool send(const uint8_t *packet, size_t length) {
        if (!l3_packet(packet, length)) return false;
        std::lock_guard lock(mutex);
        if (!active || active->pending >= PENDING_LIMIT) return false;
        auto link = active;
        ++link->pending;
        try {
            openvpn_io::post(link->io, [link, payload = std::vector<uint8_t>(packet, packet + length)] {
                if (link->live.load()) {
                    // Give the VPN protocol layer room to prepend its headers.
                    ov::BufferAllocated frame(payload.size() + 512, 0);
                    frame.init_headroom(256);
                    frame.write(payload.data(), payload.size());
                    link->parent.tun_recv(frame);
                }
                --link->pending;
            });
            return true;
        } catch (...) {
            --link->pending;
            return false;
        }
    }
private:
    std::mutex mutex;
    std::shared_ptr<Link> active;
};

struct HubClient final : ov::TunClient {
    HubClient(openvpn_io::io_context &io, ov::TunClientParent &parent, Hub &hub,
              nuvio_ovpn3_callbacks &callbacks, ov::ExternalTun::Config config)
        : parent(parent), hub(hub), callbacks(callbacks), config(std::move(config)), link(std::make_shared<Link>(io, parent)) {}

    ~HubClient() override { stop(); }

    void tun_start(const ov::OptionList &options, ov::TransportClient &transport, ov::CryptoDCSettings &) override {
        try {
            parent.tun_pre_tun_config();
            ov::TunProp::configure_builder(&negotiated, &state, config.stats.get(), transport.server_endpoint_addr(),
                                           config.tun_prop, options, nullptr, true);
            if (!negotiated.publish(callbacks)) {
                parent.tun_error(ov::Error::TUN_SETUP_FAILED, "Private packet stack rejected negotiated VPN settings");
                return;
            }
            hub.enable(link);
            parent.tun_connected();
        } catch (...) {
            stop();
            parent.tun_error(ov::Error::TUN_SETUP_FAILED, "Private packet stack setup failed");
        }
    }

    bool tun_send(ov::BufferAllocated &packet) override {
        if (!link->live || !l3_packet(packet.c_data(), packet.size())) return false;
        return callbacks.packet(callbacks.owner, packet.c_data(), packet.size()) != 0;
    }
    void stop() override { hub.retire(link); }
    void set_disconnect() override { stop(); }
    void apply_push_update(const ov::OptionList &, ov::TransportClient &) override {
        stop();
        parent.tun_error(ov::Error::TUN_SETUP_FAILED, "Changed VPN settings require a new private packet stack");
    }
    std::string tun_name() const override { return "Nuvio private packet interface"; }
    std::string vpn_ip4() const override { return state.vpn_ip4_addr.specified() ? state.vpn_ip4_addr.to_string() : ""; }
    std::string vpn_ip6() const override { return state.vpn_ip6_addr.specified() ? state.vpn_ip6_addr.to_string() : ""; }
    std::string vpn_gw4() const override { return state.vpn_ip4_gw.specified() ? state.vpn_ip4_gw.to_string() : ""; }
    std::string vpn_gw6() const override { return state.vpn_ip6_gw.specified() ? state.vpn_ip6_gw.to_string() : ""; }
    int vpn_mtu() const override { return static_cast<int>(negotiated.mtu); }

private:
    ov::TunClientParent &parent;
    Hub &hub;
    nuvio_ovpn3_callbacks &callbacks;
    ov::ExternalTun::Config config;
    std::shared_ptr<Link> link;
    Negotiated negotiated;
    ov::TunProp::State state;
};

struct HubFactory final : ov::TunClientFactory {
    HubFactory(ov::ExternalTun::Config config, Hub &hub, nuvio_ovpn3_callbacks &callbacks)
        : config(std::move(config)), hub(hub), callbacks(callbacks) {}
    bool supports_epoch_data() override { return true; }
    ov::TunClient::Ptr new_tun_client_obj(openvpn_io::io_context &io, ov::TunClientParent &parent, ov::TransportClient *) override {
        return ov::TunClient::Ptr(new HubClient(io, parent, hub, callbacks, config));
    }
    ov::ExternalTun::Config config;
    Hub &hub;
    nuvio_ovpn3_callbacks &callbacks;
};
} // namespace

struct nuvio_ovpn3_session final : api::OpenVPNClient {
    explicit nuvio_ovpn3_session(nuvio_ovpn3_callbacks callbacks) : callbacks(callbacks) {}

    ov::TunClientFactory *new_tun_factory(const ov::ExternalTun::Config &config, const ov::OptionList &) override {
        return new HubFactory(config, hub, callbacks);
    }
    // Only the VPN control/transport socket uses Windows networking directly.
    bool socket_protect(openvpn_io::detail::socket_type, std::string, bool) override { return true; }
    void event(const api::Event &e) override {
        if (closed.load()) { stop(); return; }
        if (e.name == "AUTH_FAILED") {
            hub.clear();
            callbacks.event(callbacks.owner, NUVIO_OVPN3_AUTH_REJECTED, 0);
        } else if (e.name == "CONNECTED") {
            callbacks.event(callbacks.owner, NUVIO_OVPN3_CONNECTED, ++generation);
        } else if (e.error || e.name == "DISCONNECTED" || e.name == "RECONNECTING") {
            hub.clear();
            callbacks.event(callbacks.owner, NUVIO_OVPN3_DOWN, 0);
        }
    }
    void clock_tick() override { if (closed.load()) stop(); }
    bool pause_on_connection_timeout() override { return false; }
    void log(const api::LogInfo &) override {}
    void acc_event(const api::AppCustomControlMessageEvent &) override {}
    void external_pki_cert_request(api::ExternalPKICertRequest &r) override { r.error = true; }
    void external_pki_sign_request(api::ExternalPKISignRequest &r) override { r.error = true; }

    nuvio_ovpn3_callbacks callbacks;
    Hub hub;
    std::atomic_bool closed{false}, started{false};
    uint64_t generation = 0;
};

#define NUVIO_OVPN3_API extern "C" __declspec(dllexport)

NUVIO_OVPN3_API int nuvio_ovpn3_eval(const uint8_t *profile, size_t length, int cert_optional, int legacy_cbc) {
    try {
        api::Config config;
        if (!load(profile, length, cert_optional, legacy_cbc, config)) return 0;
        auto evaluated = api::OpenVPNClientHelper().eval_config(config);
        return acceptable(evaluated) ? (evaluated.autologin ? 1 : 2) : 0;
    } catch (...) { return 0; }
}

NUVIO_OVPN3_API nuvio_ovpn3_session *nuvio_ovpn3_create(
    const uint8_t *profile, size_t length, int cert_optional, int legacy_cbc, const char *username,
    const char *password, const nuvio_ovpn3_callbacks *callbacks) {
    try {
        if (!callbacks || !callbacks->configure || !callbacks->packet || !callbacks->event) return nullptr;
        api::Config config;
        if (!load(profile, length, cert_optional, legacy_cbc, config)) return nullptr;
        auto session = std::make_unique<nuvio_ovpn3_session>(*callbacks);
        const auto evaluated = session->eval_config(config);
        if (!acceptable(evaluated)) return nullptr;
        if (!evaluated.autologin) {
            if (!username || !*username || !password || !*password) return nullptr;
            api::ProvideCreds credentials;
            credentials.username = username;
            credentials.password = password;
            if (session->provide_creds(credentials).error) return nullptr;
        }
        return session.release();
    } catch (...) { return nullptr; }
}

NUVIO_OVPN3_API int nuvio_ovpn3_run(nuvio_ovpn3_session *session) {
    if (!session || session->started.exchange(true)) return 0;
    bool success = false;
    try { success = session->closed || !session->connect().error; }
    catch (...) {}
    session->hub.clear();
    session->callbacks.event(session->callbacks.owner, success ? NUVIO_OVPN3_STOPPED : NUVIO_OVPN3_FAILED, 0);
    return success ? 1 : 0;
}

NUVIO_OVPN3_API int nuvio_ovpn3_send(nuvio_ovpn3_session *session, const uint8_t *packet, size_t length) {
    return session && !session->closed && session->hub.send(packet, length) ? 1 : 0;
}

NUVIO_OVPN3_API void nuvio_ovpn3_stop(nuvio_ovpn3_session *session) {
    if (!session) return;
    session->closed = true;
    session->hub.clear();
    session->stop();
}

NUVIO_OVPN3_API void nuvio_ovpn3_free(nuvio_ovpn3_session *session) { delete session; }
