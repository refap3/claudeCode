# 15-Minute Grid Peak Analysis and Monitor — Aigen & Vienna

**Trigger:** New Austrian network tariff rules: a higher price applies if the average grid import in any 15-minute interval exceeds **10 kW**.  
**Scope:** (1) historical check of the last ~13 months at both sites, (2) live monitor with phone warning at 8 kW at both sites.  
**Date:** 2026-10-13 / 14  
**Aigen commits:** `a440cf2` (monitor), `926cd68` (docs) in `refap3/config`, both pushed.

---

## Summary

| | Aigen | Vienna |
|---|---|---|
| Highest 15-min average (measured) | **6.46 kW** (2025-10-19 Sun 18:45) | **8.54 kW** (2026-02-15 Sun 17:15) |
| Quarters > 10 kW | **0** (whole period) | **0** in the 15-min window; **unclear for 2025-11-09** (see below) |
| Quarters > 8 kW | 0 | 1 |
| Quarters > 7 kW | 0 | 4 |
| Risk | Low — about 3.5 kW of headroom | **Real** — peaks reach about 8.5 kW, and 10 kW was possibly exceeded in Nov 2025 |
| Live monitor | Running since 2026-10-13 18:15 | Running since 2026-10-13 21:48 |

Quarter-hours are aligned to :00/:15/:30/:45 local time (Europe/Vienna), the same way the grid operator bills them.

---

## 1. Historical analysis — Aigen

### Data sources

| Source | Entity | Coverage |
|---|---|---|
| InfluxDB (raw, ~10–20 s) | `sensor.grid_consumption` (W, grid import ≥ 0) | 2025-09-08 → 2025-12-17, 2026-04-09 → today |
| InfluxDB (raw, 60 s) | `sensor.smart_meter_ts_65a_3_energy_real_consumed` (Fronius meter, kWh) | same |
| HA long-term statistics (hourly mean/max) | `sensor.solarnet_power_grid_import` | complete from 2025-09-01 |

The HA recorder keeps only 15 days (`purge_keep_days: 15`). InfluxDB has a **gap from 2025-12-18 to 2026-04-08**. For that period only hourly statistics exist. They are still enough to rule out an exceedance: the highest instantaneous value in the gap was 9.77 kW, and a 15-minute average cannot be higher than the highest instantaneous value inside it.

Two independent calculations, (a) time-weighted mean of grid power and (b) Fronius meter delta × 4, agree within 0.06 kW.

### Top quarter-hours

| Time | Avg 15 min | Instantaneous max |
|---|---:|---:|
| 2025-10-19 Sun 18:45 | **6.46 kW** | 10.80 kW |
| 2025-10-17 Fri 18:00 | 6.27 | 7.97 |
| 2025-10-17 Fri 17:45 | 5.86 | 7.11 |
| 2025-10-17 Fri 18:15 | 5.42 | 7.49 |
| 2025-10-18 Sat 07:45 | 4.82 | 8.10 |
| 2025-12-13 Sat 19:00 | 4.70 | 7.19 |
| 2026-09-30 Wed 08:00 | 4.68 | 7.51 |

Thresholds: > 4 kW: 13 · > 5 kW: 4 · > 6 kW: 2 · > 7 kW: 0 · > 10 kW: 0

### Monthly maxima

| Month | Max avg 15 min | Instantaneous max | Basis |
|---|---:|---:|---|
| 2025-09 | 3.21 | 6.55 | 15 min |
| 2025-10 | **6.46** | **10.80** | 15 min |
| 2025-11 | 0.65 | 1.13 | 15 min |
| 2025-12 | 4.73 | 9.77 | 15 min to 17th, then hourly |
| 2026-01 | ≤ 5.85 | 5.85 | hourly bound |
| 2026-02 | ≤ 1.13 | 1.13 | hourly bound |
| 2026-03 | ≤ 6.55 | 6.55 | hourly bound |
| 2026-04 | 3.35 | 5.19 | 15 min from 9th |
| 2026-05 | 2.92 | 6.55 | 15 min |
| 2026-06 | 1.36 | 4.13 | 15 min |
| 2026-07 | 1.25 | 6.55 | 15 min |
| 2026-08 | 3.53 | 6.17 | 15 min |
| 2026-09 | 4.69 | 7.51 | 15 min |
| 2026-10 | 3.00 | 5.79 | 15 min |

### Observations

- Peaks occur in the evening (17:45–19:15) and the morning (07:45–08:00) in October and December, when PV and the battery are empty.
- The single instantaneous value above 10 kW (2025-10-19 18:48) averaged out to only 6.46 kW over its quarter.
- Recurring 6.55 kW instantaneous values at night with near-zero means are probably measurement spikes.
- 2026-08-23 12:00: the hourly meter statistic shows 13.35 kWh, but power never exceeded 945 W that hour. This is a statistics artefact and was ignored.

---

## 2. Historical analysis — Vienna

### Data sources

| Source | Entity | Coverage |
|---|---|---|
| InfluxDB (raw, ~13–15 s) | `sensor.power_meter` (ESPHome pulse meter, kW) | from **2025-12-15** only |
| InfluxDB (raw) | `sensor.energy_meter_house` (ESPHome pulse counter, kWh) | from 2025-12-15 |
| MariaDB long-term statistics (hourly) | `sensor.energy_meter_house` | complete from 2025-09-01 |

Vienna has no PV, so all consumption is grid import.

### Data quality issues

- `sensor.power_meter` contains about **1000 glitch samples of 3600 kW**. They were filtered out (anything > 20 kW). They also corrupt the hourly power statistics and `sensor.total_power_consumption` (a Riemann integral of `power_meter`). That sensor shows about 9000 kWh for the period, while the pulse counter shows about 3100 kWh.
- `sensor.energy_meter_house` reset twice (2026-03-24, 2026-04-17, presumably ESP reboots). The resets were bridged.
- After filtering, counter-based and power-based results agree within 0.04 kW.

### Top quarter-hours (from 2025-12-15)

| Time | Avg 15 min |
|---|---:|
| 2026-02-15 Sun 17:15 | **8.54 kW** |
| 2026-02-07 Sat 15:30 | 7.31 |
| 2026-01-06 Tue 16:00 | 7.06 |
| 2026-01-06 Tue 16:15 | 7.00 |
| 2026-03-29 Sun 15:45 | 6.87 |
| 2026-02-18 Wed 16:15 | 6.82 |
| 2026-02-20 Fri 16:30 | 6.73 |

Thresholds: > 5 kW: 15 · > 6 kW: 11 · > 7 kW: 4 · > 8 kW: 1 · > 10 kW: 0

### Monthly maxima (15 min, kW)

| 2026-01 | 02 | 03 | 04 | 05 | 06 | 07 | 08 | 09 | 10 |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 7.06 | **8.54** | 6.87 | 4.04 | 0.86 | 2.24 | 2.85 | 1.38 | 3.67 | 1.09 |

### Sep – mid-Dec 2025 (hourly data only)

| Hour | kWh in hour | Implication for the 15-min peak |
|---|---:|---|
| **2025-11-09 Sun 16:00** | **7.17** | At least one quarter ≥ 7.17 kW. **10 kW was possible**: it only needs the other three quarters to average ≤ 6.2 kW. |
| 2025-11-13 Thu 16:00 | 5.19 | ≥ 5.2 kW |
| 2025-10-26 Sun 15:00 | 4.47 | ≥ 4.5 kW |
| 2025-11-02 Sun 17:00 | 4.08 | ≥ 4.1 kW |
| 2025-12-01 Mon 16:00 | 4.02 | ≥ 4.0 kW |

The counter rises steadily through the 2025-11-09 16:00 hour (118.8 → 126.0 kWh), so this is not a reset artefact. For comparison, on 2026-02-15 the peak hour had 5.93 kWh and its best quarter 8.54 kW, a ratio of 1.44. The same ratio applied to 2025-11-09 gives **about 10 kW**. This is an estimate, not a measurement.

### Pattern

Every quarter above 6 kW fell in the afternoon (15:00–17:45) between November and March. In summer the import stays below 3 kW.

---

## 3. Live monitor (both sites)

### Design

```
energy source ──► utility_meter (cycle: quarter-hourly)  sensor.grid_import_quarter  [kWh this quarter]
                        │
                        ├─► sensor.netzbezug_viertelstunde_bisher     = kWh × 4         (rises; equals billed value at quarter end)
                        ├─► sensor.netzbezug_viertelstunde_prognose   = (kWh + P_now × t_remaining) × 4
                        └─► sensor.netzbezug_letzte_viertelstunde     = last_period × 4  (billed avg of closed quarter; long-term stats keep peaks)

automation grid_quarter_peak_warning:
  projection > input_number.grid_quarter_warn_kw (initial 8 kW) for 1 min
    → push to Pixel 9 (current kW, so-far kW, quarter end)
    → wait for quarter to close → replace same notification (tag) with billed result
  mode: single → at most one warning per quarter
```

### Site differences

| | Aigen | Vienna |
|---|---|---|
| Energy source | `sensor.grid_import_energy`: new Riemann `integration` of `sensor.grid_consumption`, `max_sub_interval` 30 s | `sensor.energy_meter_house` (ESPHome pulse counter; utility_meter bridges ESP reboots) |
| Why | The Fronius counter only updates every 60 s, which is too coarse for quarter boundaries | The pulse counter is glitch-free, unlike `power_meter` |
| Current power for the projection | `sensor.grid_consumption` | `sensor.power_meter`, values > 20 kW treated as 0 (glitch filter) |
| Notification tag | `grid_quarter_peak` | `grid_quarter_peak_vie` (title prefixed "Wien") |
| Files | `configuration.yaml`, `sensors.yaml`, `template.yaml`, `manual_automations.yaml` | `configuration.yaml`, `input_numbers.yaml`, `templates.yaml`, `manual_automations.yaml` |
| Version control | git, `refap3/config` | **none**: backups are `*.bak.20261013_peak` in `/mnt/data/supervisor/homeassistant/` |

### Verification

- **Aigen** (18:16): reset at 18:15 confirmed; `last_period` populated; projection 2.27 kW matches a hand calculation (0.023 kWh + 2.41 kW × 810 s / 3600 → × 4).
- **Vienna** (21:49): threshold 8 kW, automation `on`, projection 0.20 kW matches a hand calculation (0.0085 kWh + 0.228 kW × 665 s / 3600 → × 4). The first full `last_period` value was not checked.
- **Aigen end-to-end test (2026-10-14):** threshold set to 1 kW and the stove switched on (3.8 kW grid import). The automation triggered at 10:18:00 and the warning push arrived on the Pixel 9. The quarter closed at 10:30 with a billed average of 1.04 kW, the result push replaced the warning at about 10:30:10 (the user confirmed both messages), and the run ended cleanly. The threshold was then set back to 8 kW.
- Vienna push not tested yet (same automation logic).

### Incidents during rollout

- **Aigen threshold:** a service call to set the helper failed (an auth header error on my side), so the threshold uses `initial: 8` in YAML. Side effect: a UI change lasts only until the next restart.
- **Vienna quoting bug:** the first append over SSH used a heredoc inside `ssh '…'`, and the outer single quotes stripped every `'` from the YAML. Templates and the automation were broken for about 3 minutes (`'sensor' is undefined`). Both files were rebuilt from the backups with the snippet piped via stdin. `ha core check` passes and the logs are clean.
- HA restarts: Aigen twice, Vienna twice.

---

## 4. Open items

1. **Test the push in Vienna** (Aigen passed on 2026-10-14): set `input_number.grid_quarter_warn_kw` to about 1 kW in the UI, switch on a large load, then set it back to 8 kW (or restart).
2. **Vienna `power_meter` glitches:** fix at the source in the ESPHome pulse-meter config (debounce or filter). This would also repair `sensor.total_power_consumption`.
3. **Vienna load management:** avoid stacking large loads (oven, cooktop, heating) on winter afternoons, when every peak above 6 kW occurred.
4. **Aigen data gaps:** InfluxDB was missing from 2025-12-18 to 2026-04-08. Worth checking that InfluxDB writes are healthy.
