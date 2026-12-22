//! In-process EasyTier peer. Java owns the VPN and Rust holds a separate TUN handle.
use easytier::{
    common::config::{ConfigFileControl, ConfigLoader, PeerConfig, TomlConfigLoader},
    common::global_ctx::{EventBusSubscriber, GlobalCtxEvent},
    launcher::NetworkInstance,
    proto::api::instance::{ConnectorStatus, PeerInfo, Route},
};
use futures::{FutureExt, executor::block_on};
use jni::{
    JNIEnv,
    objects::{JClass, JString},
    sys::{jboolean, jint, jlong, jlongArray},
};
use std::{
    net::{Ipv4Addr, SocketAddr},
    os::fd::{AsRawFd, BorrowedFd, OwnedFd},
    sync::Mutex,
};

static PEER: Mutex<Option<Peer>> = Mutex::new(None);
const HOST: Ipv4Addr = Ipv4Addr::new(10, 126, 126, 1);

// EasyTier announces Zstd to RPC peers unconditionally, even when data
// compression is off. Fail the build if we cannot read compressed IP lists.
const _: easytier::tunnel::packet_def::CompressorAlgo =
    easytier::tunnel::packet_def::CompressorAlgo::ZstdDefault;

// Values shared with OrbitVpnService. A direct route still needs an Apollo port probe.
#[repr(i32)]
enum Stage {
    Failed = -1,
    Starting = 0,
    Discovering = 1,
    WaitingForHost = 2,
    Punching = 3,
    Direct = 4,
}

enum Tunnel {
    Pending,
    Attaching(EventBusSubscriber),
    Ready,
}

struct Peer {
    // Declaration order matters: join EasyTier before closing its borrowed descriptor.
    node: NetworkInstance,
    fd: OwnedFd,
    tunnel: Tunnel,
}

impl Peer {
    fn tunnel_ready(&mut self) -> Option<bool> {
        // The launcher starts the mobile fd task *before* Instance::run clears its NIC.
        // Only the published API service proves that clear has finished.
        if let Tunnel::Pending = self.tunnel {
            let events = self.node.subscribe_event()?;
            self.node
                .get_tun_fd_sender()?
                .try_send(Some(self.fd.as_raw_fd()))
                .ok()?;
            self.tunnel = Tunnel::Attaching(events);
        }
        if let Tunnel::Attaching(events) = &mut self.tunnel {
            loop {
                match events.recv().now_or_never() {
                    None => return Some(false),
                    Some(Ok(GlobalCtxEvent::TunDeviceReady(_))) => break,
                    Some(Ok(GlobalCtxEvent::TunDeviceError(_)) | Err(_)) => return None,
                    Some(Ok(_)) => continue,
                }
            }
            self.tunnel = Tunnel::Ready;
        }
        Some(true)
    }
}

fn host_route(routes: &[Route]) -> Option<&Route> {
    routes.iter().find(|route| {
        route
            .ipv4_addr
            .and_then(|ip| ip.address)
            .map(Ipv4Addr::from)
            == Some(HOST)
    })
}

// Only a direct, open connection to the selected desktop is eligible. The
// discovery connector also reports latency, but it never carries the stream.
// Layout shared with OrbitLink: stage, RTT (us), probe loss (%), protocol, host NAT, IP version.
type Report = [jlong; 6];

fn measure(report: &mut Report, host: &Route, peers: &[PeerInfo]) {
    let Some(peer) = peers.iter().find(|p| p.peer_id == host.peer_id) else {
        return;
    };
    let preferred = peer.default_conn_id.map(|id| id.to_string());
    let live = peer
        .conns
        .iter()
        .filter(|c| !c.is_closed && c.peer_id == host.peer_id);
    // Match EasyTier Peer::select_conn when the default ID is periodically
    // cleared. Use a single sampled path for protocol, RTT and loss.
    let selected = live
        .clone()
        .find(|c| preferred.as_ref() == Some(&c.conn_id));
    let Some(conn) = selected.or_else(|| {
        live.min_by_key(|conn| {
            conn.stats
                .as_ref()
                .map(|stats| stats.latency_us)
                .filter(|us| *us > 0)
                .unwrap_or(u64::MAX)
        })
    }) else {
        return;
    };
    if let Some(tunnel) = &conn.tunnel {
        report[3] = match tunnel.tunnel_type.as_str() {
            "udp" => 1,
            "tcp" => 2,
            _ => -1,
        };
        // The overlay host is always IPv4. Only the resolved transport socket
        // tells us which address family the selected direct connection uses.
        if let Some(remote) = tunnel
            .resolved_remote_addr
            .as_ref()
            .and_then(|addr| addr.url.split_once("://")?.1.parse::<SocketAddr>().ok())
        {
            report[5] = if remote.ip().to_canonical().is_ipv6() {
                6
            } else {
                4
            };
        }
    }
    // EasyTier reports zero until the first successful ping/pong. Loss is a
    // fraction, quantized to whole percent over the most recent 100 probes.
    if let Some(stats) = &conn.stats
        && stats.latency_us > 0
    {
        report[1] = stats.latency_us as jlong;
        if (0.0..=1.0).contains(&conn.loss_rate) {
            report[2] = (conn.loss_rate * 100.0).round() as jlong;
        }
    }
}

fn network_stage(report: Option<&mut Report>) -> Option<Stage> {
    let api = {
        let mut slot = PEER.lock().ok()?;
        let peer = slot.as_mut()?;
        if !peer.node.is_easytier_running() {
            return None;
        }
        let Some(api) = peer.node.get_api_service() else {
            return Some(Stage::Starting);
        };
        if !peer.tunnel_ready()? {
            return Some(Stage::Starting);
        }
        api
    };
    // These are local in-memory snapshots. Release the lifecycle lock before reading them.
    let routes = block_on(
        api.get_peer_manage_service()
            .list_route(Default::default(), Default::default()),
    )
    .ok()?;
    if let Some(host) = host_route(&routes.routes) {
        let direct = host.cost == 1 && host.next_hop_peer_id == host.peer_id;
        if let Some(out) = report {
            if let Some(stun) = &host.stun_info {
                out[4] = i64::from(stun.udp_nat_type);
            }
            if direct {
                let peers = block_on(
                    api.get_peer_manage_service()
                        .list_peer(Default::default(), Default::default()),
                )
                .ok()?;
                measure(out, host, &peers.peer_infos);
            }
        }
        return Some(if direct {
            Stage::Direct
        } else {
            Stage::Punching
        });
    }
    let peers = block_on(
        api.get_connector_manage_service()
            .list_connector(Default::default(), Default::default()),
    )
    .ok()?;
    Some(
        if peers
            .connectors
            .iter()
            .any(|c| c.status == ConnectorStatus::Connected as i32)
        {
            Stage::WaitingForHost
        } else {
            Stage::Discovering
        },
    )
}

fn discovery_peer(endpoint: &str) -> Option<PeerConfig> {
    let (scheme, authority) = endpoint.split_once("://")?;
    let (host, port) = authority.split_once(':')?;
    if !matches!(scheme, "tcp" | "udp")
        || port.starts_with('0')
        || port.parse::<u16>().ok()? == 0
        || !port.bytes().all(|b| b.is_ascii_digit())
        || host.len() > 253
        || !host.contains('.')
        || host.ends_with(".localhost")
        || host.split('.').any(|label| {
            label.is_empty()
                || label.len() > 63
                || label.starts_with('-')
                || label.ends_with('-')
                || !label
                    .bytes()
                    .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
        })
    {
        return None;
    }
    if !host
        .rsplit('.')
        .next()?
        .bytes()
        .any(|b| b.is_ascii_lowercase())
    {
        let ip = host.parse::<Ipv4Addr>().ok()?;
        if ip.is_loopback() || ip.is_link_local() || matches!(ip.octets()[0], 0 | 224..=255) {
            return None;
        }
    }
    Some(PeerConfig {
        uri: endpoint.parse().ok()?,
        peer_public_key: None,
    })
}

fn start(key: &str, suffix: i32, fd: i32, mtu: i32, endpoint: &str) -> Option<Peer> {
    if key.len() != 64
        || !key.bytes().all(|v| v.is_ascii_hexdigit())
        || !(2..=254).contains(&suffix)
        || fd < 0
        || !matches!(mtu, 1320 | 1360 | 1380)
    {
        return None;
    }
    let text = include_str!("../peer.toml")
        .replace("{side}", "Pad")
        .replace("{suffix}", &suffix.to_string())
        .replace("{network}", &key[..16])
        .replace("{key}", &key[16..]);
    let config = TomlConfigLoader::new_from_str(&text).ok()?;
    if !endpoint.is_empty() {
        let mut peers = config.get_peers();
        let custom = discovery_peer(endpoint)?;
        if !peers.iter().any(|peer| peer.uri == custom.uri) {
            peers.push(custom);
            config.set_peers(peers);
        }
    }
    let mut flags = config.get_flags();
    if !flags.p2p_only
        || !flags.disable_relay_data
        || !flags.relay_network_whitelist.is_empty()
        || !flags.enable_encryption
        || !flags.disable_upnp
        || flags.encryption_algorithm != "aes-256-gcm"
    {
        return None;
    }
    // The pad uses exactly one destination. Its Apollo probe wakes EasyTier's
    // direct connector on demand instead of waiting for the background scan.
    flags.lazy_p2p = true;
    flags.mtu = mtu as u32;
    config.set_flags(flags);
    // SAFETY: ParcelFileDescriptor remains open throughout this JNI call.
    // EasyTier sets close_fd_on_drop(false), so only OwnedFd closes the duplicate.
    let fd = unsafe { BorrowedFd::borrow_raw(fd) }
        .try_clone_to_owned()
        .ok()?;
    let mut node = NetworkInstance::new(config, ConfigFileControl::STATIC_CONFIG);
    node.start().ok()?;
    Some(Peer {
        node,
        fd,
        tunnel: Tunnel::Pending,
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_limelight_OrbitVpnService_openNetwork(
    mut env: JNIEnv,
    _: JClass,
    secret: JString,
    suffix: jint,
    fd: jint,
    mtu: jint,
    endpoint: JString,
) -> jboolean {
    let Ok(value) = env.get_string(&secret) else {
        return 0;
    };
    let Ok(key) = value.to_str() else {
        return 0;
    };
    let Ok(uri) = env.get_string(&endpoint) else {
        return 0;
    };
    let Ok(uri) = uri.to_str() else { return 0 };
    let Ok(mut slot) = PEER.lock() else {
        return 0;
    };
    if slot.is_some() {
        return 0;
    }
    *slot = start(key, suffix, fd, mtu, uri);
    slot.is_some().into()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_limelight_OrbitVpnService_stopNetwork(_: JNIEnv, _: JClass) {
    let peer = PEER.lock().ok().and_then(|mut slot| slot.take());
    if let Some(peer) = peer {
        // EasyTier joins its runtime on drop. Java may now close its original fd.
        // If spawning fails the closure is dropped here and still cleans up the peer.
        let _ = std::thread::Builder::new().spawn(move || drop(peer));
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_limelight_OrbitVpnService_networkRunning(
    _: JNIEnv,
    _: JClass,
) -> jboolean {
    PEER.lock()
        .is_ok_and(|v| v.as_ref().is_some_and(|p| p.node.is_easytier_running()))
        .into()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_limelight_OrbitVpnService_networkStage(
    _: JNIEnv,
    _: JClass,
) -> jint {
    network_stage(None).unwrap_or(Stage::Failed) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_limelight_OrbitVpnService_networkReport(
    env: JNIEnv,
    _: JClass,
) -> jlongArray {
    let mut out: Report = [-1; 6];
    out[0] = network_stage(Some(&mut out)).unwrap_or(Stage::Failed) as jlong;
    let Ok(array) = env.new_long_array(out.len() as jint) else {
        return std::ptr::null_mut();
    };
    if env.set_long_array_region(&array, 0, &out).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}
