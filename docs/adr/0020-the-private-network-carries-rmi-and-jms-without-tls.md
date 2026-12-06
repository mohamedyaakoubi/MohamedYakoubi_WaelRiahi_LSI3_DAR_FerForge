# ADR 0020: The private network carries RMI and JMS without TLS of their own

**Status:** Accepted, 2026-12-06

## Context

The first design (section 3.2, section 6, threat row T12) named "RMI over TLS, JMS over TLS" between the laptops and the cloud machine, and TLS socket factories on the RMI services. At slice S11 none of this exists: RMI uses the JDK's plain sockets (with time limits, `RmiTimeouts`) and the broker listens on `tcp://`.

What the links already have:

- **Where the ports listen.** The RMI registry (1099), the RMI service (1100), the broker (61616) and the presence port (9876/udp) are published on the cloud machine's private-network address only, and the cloud firewall has no rule for them (`deploy/vm-startup.sh`, threat row T21). Nothing on the internet can open them.
- **The private network.** Tailscale's documentation says its data plane "uses WireGuard as its primary mechanism to encrypt communication between Tailscale devices", end to end, also when traffic is relayed (tailscale.com, "Tailscale encryption", read 2026-12-06). Each device has its own key and joins only when a team member approves it.
- **Signatures inside the messages.** Every evaluation, organizer command and heartbeat is signed with Ed25519 by the person's own key; the server signs every receipt and round view, and the judge's app pins the server's key at enrollment (T2, T15, T33, T38). A message changed on the way is refused whatever the transport.
- **What travels.** Marks, comment texts, judge pseudonyms and rankings. No password, no code after enrollment, no key. The one-time enrollment code crosses once.

Options considered:

1. **TLS on RMI and JMS as well.** `SslRMIClientSocketFactory` and `SslRMIServerSocketFactory` for RMI, `ssl://` for the broker, a certificate for the server and a trust store on every laptop, the gateway, the bridge and the bots, with mutual TLS to authenticate each client.
2. **Rely on the private network, and say so.** Keep plain RMI and JMS inside WireGuard; keep the signatures as the end-to-end check.

## Decision

Option 2.

- RMI, JMS and UDP stay inside the private network and never face the internet (constraint, T21). WireGuard gives encryption, integrity and a key per device on every packet between a laptop and the cloud machine.
- The application does not rely on the transport for integrity or authorship: signatures and the pinned server key do that, end to end, from the laptop that pressed "send" to the record.
- The web gateway reaches the server on the same machine, through the machine's private-network address; that traffic never leaves the machine.
- Browsers use HTTPS and WSS, which end at the TLS proxy in front of the gateway (design section 13).

## Consequences

- ASVS v5.0.0-12.3.1 (an encrypted protocol for all connections) and 12.3.5 (strong authentication of each endpoint) are met by WireGuard and the signatures; v5.0.0-12.3.4 (internal TLS trusts only specific certificates) is not met with TLS: the role of the trusted certificate is taken by the device keys of the private network and by the pinned server signing key (T33). Threat row T92 records this.
- No certificate to issue, renew, copy to each laptop or let expire during a round. A judge's app needs nothing more than the server's private-network name.
- **Accepted:** any device admitted to the private network can reach the ports and read the traffic of its own connections; it still cannot sign as a judge or as the server. The private network holds only the team's own machines and the cloud machine. Access rules on the private network (Tailscale's access control lists) could narrow this to the needed ports; that is a change to the team's account, not to this repository.
- **Accepted:** if a laptop ever had to reach the server without the private network (a judge on a network that blocks WireGuard), this decision would have to be revisited before opening any port: option 1 would then be required.
- The design's network figure and interface list are corrected to say "inside WireGuard" instead of "over TLS".
