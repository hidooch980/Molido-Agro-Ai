"""Panther X2 / ChirpStack EU868 connection wave tests.

All frames here are synthetic test fixtures; nothing is shipped as data.
"""
import base64
import os
import secrets
from datetime import datetime, timezone

os.environ.setdefault("MOLIDO_JWT_SECRET", secrets.token_hex(32))
os.environ.setdefault("MOLIDO_DATA_KEY", base64.b64encode(secrets.token_bytes(32)).decode())

import pytest
from fastapi.testclient import TestClient

import app
from lorawan_decoders import decode_cayenne_lpp, decode_dragino_lht65, decode_uplink

SECRET = "panther-test-secret-longer-than-32-characters"
# Dragino LHT65 documented example frame (FPort 2):
# BatV 3.062, TempC_SHT 28.29, Hum_SHT 88.6, TempC_DS (probe) 27.81
LHT65_FRAME = bytes.fromhex("CBF60B0D0376010ADD7FFF")


def test_lht65_decoder_documented_frame():
    decoded = decode_dragino_lht65(LHT65_FRAME)
    assert decoded["batteryV"] == 3.062
    assert decoded["temperatureC"] == 28.29
    assert decoded["relativeHumidityPct"] == 88.6
    assert decoded["probeTemperatureC"] == 27.81


def test_lht65_decoder_rejects_wrong_length():
    with pytest.raises(ValueError):
        decode_dragino_lht65(b"\x01\x02\x03")


def test_cayenne_lpp_decoder():
    # ch1 temperature 25.0C, ch2 humidity 62.5%, ch3 analog (battery) 3.60V
    frame = bytes([0x01, 0x67, 0x00, 0xFA, 0x02, 0x68, 0x7D, 0x03, 0x02, 0x01, 0x68])
    decoded = decode_cayenne_lpp(frame)
    assert decoded["temperatureC"] == 25.0
    assert decoded["relativeHumidityPct"] == 62.5
    assert decoded["batteryV"] == 3.6


def test_cayenne_lpp_rejects_unknown_type():
    with pytest.raises(ValueError):
        decode_cayenne_lpp(bytes([0x01, 0xFF, 0x00]))


def test_auto_decoder_prefers_object_aliases():
    event = {"object": {"TempC_SHT": 24.5, "Hum_SHT": 55.0, "BatV": 3.7}}
    decoded = decode_uplink("AUTO", event)
    assert decoded["temperatureC"] == 24.5
    assert decoded["relativeHumidityPct"] == 55.0
    assert decoded["batteryV"] == 3.7


def make_client(tmp_path, monkeypatch, with_secret=True):
    monkeypatch.setattr(app, "DB_PATH", tmp_path / "panther.sqlite3")
    if with_secret:
        monkeypatch.setenv("MOLIDO_CHIRPSTACK_INGEST_SECRET", SECRET)
    else:
        monkeypatch.delenv("MOLIDO_CHIRPSTACK_INGEST_SECRET", raising=False)
    app.init_db()
    client = TestClient(app.app)
    token = client.post("/v1/auth/register", json={
        "username": "panther_owner", "password": "strong-password-panther",
    }).json()["accessToken"]
    headers = {"Authorization": f"Bearer {token}"}
    greenhouse = {
        "idempotencyKey": "gh-create-panther", "entityType": "greenhouse",
        "entityId": "gh-hidoch-1", "operation": "CREATE",
        "payload": {"name": "سالن ۱ هیدوچ"}, "baseVersion": 0,
    }
    assert client.post("/v1/sync/push", json={"operations": [greenhouse]}, headers=headers).status_code == 200
    return client, headers


def uplink_event(dev_eui, f_cnt, raw_frame):
    return {
        "deviceInfo": {"devEui": dev_eui, "deviceName": "lht65-hall-1"},
        "fCnt": f_cnt,
        "fPort": 2,
        "time": datetime.now(timezone.utc).isoformat(),
        "data": base64.b64encode(raw_frame).decode(),
        "rxInfo": [{"gatewayId": "0011223344556677", "rssi": -87, "snr": 7.5}],
    }


def test_chirpstack_http_integration_lht65_end_to_end(tmp_path, monkeypatch):
    client, headers = make_client(tmp_path, monkeypatch)
    mapped = client.post("/v1/sensors/devices", json={
        "devEui": "a840410001122334", "greenhouseId": "gh-hidoch-1",
        "sensorId": "lht65-1", "decoder": "DRAGINO_LHT65", "name": "دمای سالن ۱",
    }, headers=headers)
    assert mapped.status_code == 200
    assert mapped.json()["band"] == "EU868"

    event = uplink_event("A840410001122334", 42, LHT65_FRAME)
    # Fail-closed: no auth header, wrong secret.
    assert client.post("/v1/integrations/chirpstack/uplink?event=up", json=event).status_code == 401
    assert client.post("/v1/integrations/chirpstack/uplink?event=up", json=event,
                       headers={"X-Molido-ChirpStack-Secret": "wrong"}).status_code == 401
    # Non-uplink events are ignored, not stored.
    ignored = client.post("/v1/integrations/chirpstack/uplink?event=join", json=event,
                          headers={"X-Molido-ChirpStack-Secret": SECRET})
    assert ignored.json()["status"] == "ignored"

    accepted = client.post("/v1/integrations/chirpstack/uplink?event=up", json=event,
                           headers={"X-Molido-ChirpStack-Secret": SECRET})
    assert accepted.status_code == 200, accepted.text
    assert accepted.json()["status"] == "accepted"

    status = client.get("/v1/sensors/greenhouses/gh-hidoch-1/status", headers=headers).json()
    assert status["status"] == "ONLINE"
    assert status["temperatureC"] == 28.29
    assert status["relativeHumidityPct"] == 88.6
    assert status["probeTemperatureC"] == 27.81
    assert status["batteryV"] == 3.062
    assert status["gatewayEui"] == "0011223344556677"
    assert status["rssi"] == -87

    # Same frame counter again (second gateway / HTTP retry) is a duplicate.
    duplicate = client.post("/v1/integrations/chirpstack/uplink?event=up", json=event,
                            headers={"X-Molido-ChirpStack-Secret": SECRET})
    assert duplicate.json()["status"] == "duplicate"
    history = client.get("/v1/sensors/greenhouses/gh-hidoch-1/readings", headers=headers).json()
    assert len(history["readings"]) == 1

    devices = client.get("/v1/sensors/devices", headers=headers).json()["devices"]
    assert devices[0]["status"] == "ONLINE"
    assert devices[0]["decoder"] == "DRAGINO_LHT65"
    gateways = client.get("/v1/sensors/gateways", headers=headers).json()["gateways"]
    assert gateways[0]["gatewayEui"] == "0011223344556677"
    assert gateways[0]["status"] == "ONLINE"

    # Unregistered device is rejected, never auto-created.
    unknown = uplink_event("FFFFFFFFFFFFFFFF", 1, LHT65_FRAME)
    assert client.post("/v1/integrations/chirpstack/uplink?event=up", json=unknown,
                       headers={"X-Molido-ChirpStack-Secret": SECRET}).status_code == 404

    deleted = client.delete("/v1/sensors/devices/A840410001122334", headers=headers)
    assert deleted.status_code == 200
    assert client.get("/v1/sensors/devices", headers=headers).json()["devices"] == []


def test_uplink_fail_closed_without_server_secret(tmp_path, monkeypatch):
    client, headers = make_client(tmp_path, monkeypatch, with_secret=False)
    event = uplink_event("A840410001122334", 1, LHT65_FRAME)
    response = client.post("/v1/integrations/chirpstack/uplink?event=up", json=event,
                           headers={"X-Molido-ChirpStack-Secret": SECRET})
    assert response.status_code == 503
