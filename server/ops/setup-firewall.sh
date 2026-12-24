#!/usr/bin/env bash
set -euo pipefail

# Isolink コンテナ (br-isolink / 172.28.50.0/24) から内部ネットワークおよびホスト自身への通信を遮断する。
# Docker 起動後に実行されること（systemd: After=docker.service）。

BRIDGE="br-isolink"
SUBNET="172.28.50.0/24"

# DOCKER-USER チェーン（FORWARD 経由の外向き通信）
iptables -N ISOLINK_EGRESS 2>/dev/null || iptables -F ISOLINK_EGRESS
iptables -A ISOLINK_EGRESS -i "$BRIDGE" -o "$BRIDGE" -j RETURN
iptables -A ISOLINK_EGRESS -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN
iptables -A ISOLINK_EGRESS -s "$SUBNET" -d 10.0.0.0/8 -j DROP
iptables -A ISOLINK_EGRESS -s "$SUBNET" -d 172.16.0.0/12 -j DROP
iptables -A ISOLINK_EGRESS -s "$SUBNET" -d 192.168.0.0/16 -j DROP
iptables -A ISOLINK_EGRESS -s "$SUBNET" -d 169.254.0.0/16 -j DROP
iptables -A ISOLINK_EGRESS -s "$SUBNET" -d 100.64.0.0/10 -j DROP
iptables -A ISOLINK_EGRESS -s "$SUBNET" -d 127.0.0.0/8 -j DROP
iptables -A ISOLINK_EGRESS -j RETURN

while iptables -C DOCKER-USER -s "$SUBNET" -j ISOLINK_EGRESS 2>/dev/null; do
  iptables -D DOCKER-USER -s "$SUBNET" -j ISOLINK_EGRESS
done
iptables -I DOCKER-USER 1 -s "$SUBNET" -j ISOLINK_EGRESS

# INPUT チェーン（コンテナからホスト自身への接続を遮断）
iptables -N ISOLINK_INPUT 2>/dev/null || iptables -F ISOLINK_INPUT
iptables -A ISOLINK_INPUT -i "$BRIDGE" -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
iptables -A ISOLINK_INPUT -i "$BRIDGE" -j DROP

while iptables -C INPUT -i "$BRIDGE" -j ISOLINK_INPUT 2>/dev/null; do
  iptables -D INPUT -i "$BRIDGE" -j ISOLINK_INPUT
done
iptables -I INPUT 1 -i "$BRIDGE" -j ISOLINK_INPUT
