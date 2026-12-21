"""Raw LoRaWAN payload decoders for greenhouse climate nodes.

Decoders turn the base64 ``data`` field of a ChirpStack v4 uplink into the
canonical reading fields used by sensor_api. They never invent values: a
payload that does not match the declared format raises ValueError.
"""
from __future__ import annotations

import base64
import binascii
from typing import Any

DECODERS = ("AUTO", "DRAGINO_LHT65", "CAYENNE_LPP", "CHIRPSTACK_OBJECT")


def _int16(raw: bytes, offset: int) -> int:
    value = (raw[offset] << 8) | raw[offset + 1]
    return value - 0x10000 if value & 0x8000 else value


def decode_dragino_lht65(raw: bytes) -> dict[str, Any]:
    """Dragino LHT65/LHT65N uplink (FPort 2): BAT(2) TempSHT(2) HumSHT(2)
    ExtType(1) ExtValue(4, optional). Ext type 1 = DS18B20 probe,
    5 = BH1750 illuminance."""
    if len(raw) not in (7, 11):
        raise ValueError("LHT65 payload must be 7 or 11 bytes")
    battery_v = (((raw[0] << 8) | raw[1]) & 0x3FFF) / 1000.0
    temperature = _int16(raw, 2) / 100.0
    humidity = ((raw[4] << 8) | raw[5]) / 10.0
    result: dict[str, Any] = {
        "temperatureC": temperature,
        "relativeHumidityPct": humidity,
        "batteryV": round(battery_v, 3),
    }
    ext_type = raw[6] & 0x7F
    if len(raw) == 11 and ext_type == 1:
        result["probeTemperatureC"] = _int16(raw, 7) / 100.0
    elif len(raw) == 11 and ext_type == 5:
        result["illuminanceLux"] = float((raw[7] << 8) | raw[8])
    return result


# CayenneLPP type -> (size, decoder). Only climate-relevant types are
# accepted; unknown types abort decoding instead of guessing offsets.
_LPP_TYPES = {
    0x02: (2, lambda b: ("temperatureC", _int16(b, 0) / 10.0)),          # analog input fallback handled below
    0x67: (2, lambda b: ("temperatureC", _int16(b, 0) / 10.0)),          # temperature
    0x68: (1, lambda b: ("relativeHumidityPct", b[0] / 2.0)),            # humidity
    0x65: (2, lambda b: ("illuminanceLux", float((b[0] << 8) | b[1]))),  # illuminance
    0x73: (2, lambda b: ("pressureHpa", ((b[0] << 8) | b[1]) / 10.0)),   # barometer
    0x88: (9, None),                                                      # GPS: skipped, fixed size
    0x00: (1, None),                                                      # digital input: skipped
    0x01: (1, None),                                                      # digital output: skipped
    0x03: (2, None),                                                      # analog output: skipped
    0x71: (6, None),                                                      # accelerometer: skipped
    0x86: (6, None),                                                      # gyrometer: skipped
}


def decode_cayenne_lpp(raw: bytes) -> dict[str, Any]:
    result: dict[str, Any] = {}
    offset = 0
    while offset < len(raw):
        if offset + 2 > len(raw):
            raise ValueError("Truncated CayenneLPP frame")
        channel, kind = raw[offset], raw[offset + 1]
        if kind not in _LPP_TYPES:
            raise ValueError(f"Unsupported CayenneLPP type 0x{kind:02x}")
        size, decoder = _LPP_TYPES[kind]
        start = offset + 2
        if start + size > len(raw):
            raise ValueError("Truncated CayenneLPP value")
        if decoder is not None and kind != 0x02:
            key, value = decoder(raw[start:start + size])
            # First temperature/humidity channel wins; later channels of the
            # same kind are kept as probe values instead of overwriting.
            if key == "temperatureC" and key in result:
                result.setdefault("probeTemperatureC", value)
            else:
                result.setdefault(key, value)
        elif kind == 0x02:
            # Analog input: commonly battery volts on DIY nodes.
            result.setdefault("batteryV", round(_int16(raw, start) / 100.0, 3))
        offset = start + size
    if "temperatureC" not in result or "relativeHumidityPct" not in result:
        raise ValueError("CayenneLPP frame lacks temperature or humidity channel")
    return result


_OBJECT_ALIASES = {
    "temperatureC": ("temperatureC", "TempC_SHT", "temperature", "tempC", "TempC"),
    "relativeHumidityPct": ("relativeHumidityPct", "Hum_SHT", "humidity", "humidityPct", "Hum"),
    "probeTemperatureC": ("probeTemperatureC", "TempC_DS", "probeTempC"),
    "batteryV": ("batteryV", "BatV", "battery"),
    "illuminanceLux": ("illuminanceLux", "Illum", "lux"),
}


def decode_chirpstack_object(obj: dict[str, Any]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for canonical, aliases in _OBJECT_ALIASES.items():
        for alias in aliases:
            if alias in obj and obj[alias] is not None:
                result[canonical] = float(obj[alias])
                break
    if "temperatureC" not in result or "relativeHumidityPct" not in result:
        raise ValueError("Decoded object lacks temperature or humidity")
    return result


def decode_uplink(decoder: str, event: dict[str, Any]) -> dict[str, Any]:
    """Decode one ChirpStack v4 uplink event using the device decoder."""
    decoder = (decoder or "AUTO").upper()
    if decoder not in DECODERS:
        raise ValueError(f"Unknown decoder: {decoder}")
    obj = event.get("object") or event.get("decoded_payload") or {}
    if decoder == "CHIRPSTACK_OBJECT":
        return decode_chirpstack_object(obj)
    raw_b64 = event.get("data") or ""
    raw: bytes | None = None
    if raw_b64:
        try:
            raw = base64.b64decode(str(raw_b64), validate=True)
        except (binascii.Error, ValueError):
            raise ValueError("Uplink data is not valid base64")
    if decoder == "DRAGINO_LHT65":
        if raw is None:
            raise ValueError("Uplink has no raw data for LHT65 decoder")
        return decode_dragino_lht65(raw)
    if decoder == "CAYENNE_LPP":
        if raw is None:
            raise ValueError("Uplink has no raw data for CayenneLPP decoder")
        return decode_cayenne_lpp(raw)
    # AUTO: prefer an already-decoded ChirpStack object, then raw formats.
    if obj:
        try:
            return decode_chirpstack_object(obj)
        except (ValueError, TypeError):
            pass
    if raw is None:
        raise ValueError("Uplink has neither decoded object nor raw data")
    f_port = event.get("fPort")
    errors = []
    candidates = []
    if len(raw) in (7, 11) and f_port in (2, None):
        candidates.append(decode_dragino_lht65)
    candidates.append(decode_cayenne_lpp)
    if decode_dragino_lht65 not in candidates:
        candidates.append(decode_dragino_lht65)
    for candidate in candidates:
        try:
            return candidate(raw)
        except ValueError as exc:
            errors.append(str(exc))
    raise ValueError("No decoder matched uplink payload: " + "; ".join(errors))
