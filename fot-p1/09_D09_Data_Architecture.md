# D09 — Data Architecture

| Field | Value |
|---|---|
| Deliverable | D09 — Data Architecture |
| Date | 2026-12-15 |
| Canonical entity register | `registers/entities.csv`, `registers/entities.md`, `registers/entities.json` (32 required entities) |
| Related diagram | `diagrams/13_erd.mmd` |
| Status | Design for review; retention and provider licences remain open |

## 9.1 Data principles and conventions

### 9.1.1 Core conventions

| Concern | Rule |
|---|---|
| Identifiers | UUIDv7 for new internal records (time-ordered, index-friendly); natural unique constraints for dedupe/reproducibility; never reuse IDs |
| Money/quantities | Decimal strings at API boundaries and decimal types in storage; binary floating point is not used for orders, cash, risk, or prices. Float is permitted only inside numerical models with declared precision. |
| Time | All stored timestamps are UTC (`timestamptz`/UTC integer microseconds). APIs use ISO 8601 UTC. Display uses the user's selected IANA timezone. Both `event_time` and `known_at` are stored where they differ. |
| Feed identity | Every market observation belongs to a `feed_id` and `provider_id`; no query or chart silently merges feeds. |
| Provenance | Every derived record links to input record IDs/hashes, feed IDs, code/spec version, policy version, and model version where relevant. |
| Immutability | Decision, signal version, risk assessment, order event, execution, trade, audit, and data-quality events are append-only. Corrections supersede, never overwrite. |
| Versioning | Every schema, strategy, policy, prompt, model, dataset, manifest, and API contract has a version. |
| Tenant/install isolation | Every user-owned row carries `install_id` (or is reachable through an owned parent). Backend authorization scopes queries by install; no IDOR by object ID alone. |
| Secrets | Secrets never live in domain tables. Stores hold a `secret_ref` pointing to the secret manager. |
| Licences | Each feed/dataset has licence/entitlement metadata that gates retention, export, display, and redistribution. |
| Deletion | User-deletable data is distinguished from audit/immutable records. Deletion is a policy-controlled workflow, not an ad-hoc DELETE. |

### 9.1.2 Data classification and handling

| Class | Examples | Storage / access | Backup | Export |
|---|---|---|---|---|
| **Secret** | Provider API keys, broker tokens/client secrets, backup keys, DB passwords | Secret manager/KMS only; never logged; access audited | Not in app/user backup; separate encrypted vault backup | Never exported to client |
| **Sensitive personal/account** | Install identity, broker account masked ref, user settings, trade history, notes | Encrypted at rest; install-scoped API; redacted logs | Encrypted backup per policy; broker secrets excluded | User-export allowed; redact secrets |
| **Licensed market data** | Candles, ticks, quotes, depth, historical datasets | Private DB/object storage with feed licence tag; access control | Per provider licence | Gated by feed export policy; no raw redistribution |
| **Derived/decision data** | Analyses, hypotheses, decisions, risk, signals, orders, trades, reviews, memory | Event store + object storage; install-scoped; immutable history | Included in core backups | User can export their records; audit retention rules apply |
| **Operational/telemetry** | Logs, metrics, crash reports, provider health | Redacted/bounded retention; least privilege | Per observability policy | Diagnostics only; no secrets |
| **Public/reference** | Instrument master, sessions, calendar, published policy text | Read-only to clients; versioned | Included in backups | Exportable |

### 9.1.3 Storage allocation

| Store | Contents | Why |
|---|---|---|
| PostgreSQL (partitioned/time-series as needed) | Instruments, provider registry, sessions, canonical candles metadata/rows (or hot partitions), snapshots, analyses, decisions, signals, risk, orders, executions, ledger, trades, reviews, memory index, audit, sync, job specs | Transactions, constraints, idempotency, joins, event ordering, audit |
| Object storage (private, encrypted) | Raw provider payloads, Parquet history, large tick archives, backtest artifacts, Monte Carlo outputs, redacted AI payloads, backup bundles | Cheap immutable blobs with lifecycle rules and content hashes |
| Android Room | Cached read models, drawings, layouts, outbox, sync cursors, small local tables | Offline-first UI; never authoritative for risk/orders/signals |
| Android DataStore | Small app preferences/settings/install state (non-secret); small encrypted install credential if Keystore/Tink-wrapped | Lightweight local state |
| Android Keystore | Per-install non-exportable key | Protects local install credential; not a database |
| Secret manager/KMS | Provider/broker secrets, signing keys, backup keys | Central secret custody, rotation, audit |

## 9.2 Entity catalogue

### 9.2.1 Required entities (32)

Every entity below is specified with purpose, primary key, important fields, relationships, indexing, retention, immutability, and versioning. The same register is available as a CSV for implementation planning.

#### MarketInstrument
- **Purpose:** Canonical identity and contract metadata for every tradable or analytical instrument.
- **Primary key:** instrument_id (UUIDv7)
- **Important fields:** canonical_symbol, display_name, asset_class, exchange_or_venue, quote_currency, base_currency, tick_size, price_precision, lot_or_contract_size, min_size, tick_value, trading_calendar_id, status, metadata_version, created_at, updated_at
- **Relationships:** 1→N Candle/Tick/Snapshot; N↔N DataProvider via ProviderInstrumentMapping; 1→N VirtualOrder/Position; referenced by Signal, TradePlan, StrategyVersion coverage.
- **Indexing considerations:** Unique(canonical_symbol, exchange_or_venue); index(asset_class, status); GIN/trigram on display_name for search.
- **Retention:** Permanent; superseded metadata kept as versions.
- **Immutability requirements:** Identity immutable; metadata changes are versioned, never overwritten.
- **Versioning:** metadata_version + effective_from/effective_to; broker/provider mappings versioned separately.

#### DataProvider
- **Purpose:** Registry of market-data, broker-data, and historical-data sources and their licences/entitlements.
- **Primary key:** provider_id
- **Important fields:** name, provider_type, adapter_id, base_urls, licence_ref, entitlement_notes, asset_classes, status, created_at, updated_at
- **Relationships:** 1→N ProviderFeed; 1→N Candle/Tick/Snapshot via feed; 1→N DataQualityEvent; 1→N BrokerConnection where applicable.
- **Indexing considerations:** Unique(name, provider_type); index(status).
- **Retention:** Permanent with licence history.
- **Immutability requirements:** No hard delete; status changes and licence amendments audited.
- **Versioning:** config_version; licence_ref changes create new audit event.

#### MarketDataSnapshot
- **Purpose:** Point-in-time manifest of the market data and quality state visible to an analysis or decision.
- **Primary key:** snapshot_id (UUIDv7)
- **Important fields:** instrument_id, as_of_utc, known_at_utc, feeds[], timeframes[], data_revision_hashes[], quality_score, quality_state, freshness_ms, gaps[], manifest_hash, created_at
- **Relationships:** N→1 instrument; referenced by AnalysisRecord, DecisionSnapshot, Signal, StrategyExperiment, backtests.
- **Indexing considerations:** index(instrument_id, as_of_utc); unique(manifest_hash).
- **Retention:** Per audit/retention policy; at least as long as dependent decisions/signals.
- **Immutability requirements:** Immutable once sealed; content-addressed.
- **Versioning:** New snapshot for any new data/revision; never mutated.

#### Candle
- **Purpose:** Canonical OHLCV bar per instrument/feed/timeframe/open time with revision support.
- **Primary key:** candle_id (UUIDv7); natural unique key (instrument_id, feed_id, timeframe, open_time_utc, revision)
- **Important fields:** instrument_id, feed_id, provider_id, timeframe, open_time_utc, close_time_utc, open, high, low, close (decimal strings), volume, volume_unit, original_symbol, source_record_ref, ingestion_time_utc, known_at_utc, revision, is_closed, validation_status, quality_flags
- **Relationships:** N→1 instrument/feed; parent raw payload; used by indicators/strategies/backtests.
- **Indexing considerations:** Unique(instrument_id, feed_id, timeframe, open_time_utc, revision); index(instrument_id, timeframe, close_time_utc); BRIN/time index on open_time_utc; partial index is_closed.
- **Retention:** Per provider licence/D13-18; proposed 1m and higher retained per licence, raw ticks separate.
- **Immutability requirements:** Closed/reported values immutable; corrections inserted as new revision referencing prior candle_id.
- **Versioning:** revision integer + supersedes_candle_id + revision_reason.

#### Tick
- **Purpose:** Canonical tick/trade/quote event for microstructure and precise simulation where licensed.
- **Primary key:** tick_id (UUIDv7); dedupe_key(provider_id, feed_id, instrument_id, source_time_utc, sequence, type)
- **Important fields:** instrument_id, feed_id, provider_id, event_type(trade/quote/bid/ask), source_time_utc, ingestion_time_utc, known_at_utc, bid, ask, last, bid_size, ask_size, trade_size, sequence, source_record_ref, validation_status, raw_payload_hash
- **Relationships:** N→1 instrument/feed; aggregated into candles/snapshots; used by virtual fills and microstructure.
- **Indexing considerations:** BRIN(source_time_utc); index(instrument_id, feed_id, source_time_utc); unique dedupe_key.
- **Retention:** Per licence; proposed 12 months hot + licensed cold archive.
- **Immutability requirements:** Append-only; corrected provider records create a new revision event, never delete raw.
- **Versioning:** revision/supersedes_tick_id for provider corrections; raw hash retained.

#### MarketSession
- **Purpose:** Versioned trading sessions, holidays, and daylight-saving-aware market hours.
- **Primary key:** session_id
- **Important fields:** calendar_id, instrument_or_venue, timezone_iana, session_type, open_local, close_local, days_of_week, holiday_ref, effective_from, effective_to, version
- **Relationships:** N→1 MarketInstrument/Venue calendar; used by candle validation, Risk Engine, charts, backtests.
- **Indexing considerations:** index(calendar_id, effective_from); unique(calendar_id, session_type, effective_from, version).
- **Retention:** Permanent historical versions.
- **Immutability requirements:** Published versions immutable; new version for rule changes.
- **Versioning:** version + effective range; decisions/backtests pin calendar version.

#### DataQualityEvent
- **Purpose:** Auditable record of gaps, duplicates, stale feeds, revisions, rejects, and quality-state changes.
- **Primary key:** dq_event_id (UUIDv7)
- **Important fields:** instrument_id, feed_id, event_type, severity, detected_at_utc, window_start_utc, window_end_utc, details_json, quality_score_before, quality_score_after, source_record_ref, resolved_at_utc, resolution_note
- **Relationships:** N→1 instrument/feed; linked to snapshot/candle/tick; surfaced in charts and audits.
- **Indexing considerations:** index(instrument_id, detected_at_utc); index(feed_id, severity, resolved_at_utc).
- **Retention:** Permanent audit; or per D13-18.
- **Immutability requirements:** Append-only; resolution is a new event or immutable update with audit.
- **Versioning:** Event schema version; corrections are new linked events.

#### AnalysisRecord
- **Purpose:** One versioned market-intelligence run for an instrument/timeframe/regime: features, detectors, hypotheses, and evidence.
- **Primary key:** analysis_id (UUIDv7)
- **Important fields:** instrument_id, snapshot_id, timeframe, analysis_type, feature_set_version, detector_versions[], regime_id, hypotheses_json, evidence_refs[], data_quality_state, status, started_at_utc, completed_at_utc, code_version, config_hash, result_hash
- **Relationships:** N→1 snapshot/regime; 1→N hypotheses via JSON/evidence refs; referenced by DecisionSnapshot, Signal, StrategyExperiment.
- **Indexing considerations:** index(instrument_id, completed_at_utc); index(snapshot_id); unique(result_hash).
- **Retention:** At least lifetime of dependent decisions/signals; proposed permanent derived record.
- **Immutability requirements:** Sealed result immutable; rerun produces new analysis_id.
- **Versioning:** feature/detector/code/config versions recorded; result_hash content address.

#### MarketRegime
- **Purpose:** Regime classification instance with probabilities/labels and UNKNOWN support.
- **Primary key:** regime_id (UUIDv7)
- **Important fields:** instrument_id, timeframe, snapshot_id, regime_label, probabilities_json, volatility_bucket, trend_score, range_score, session_context, method_version, confidence, classified_at_utc, known_at_utc, valid_until_utc
- **Relationships:** N→1 snapshot; 1→N AnalysisRecord/StrategyEligibility/DecisionSnapshot.
- **Indexing considerations:** index(instrument_id, timeframe, classified_at_utc); index(regime_label).
- **Retention:** Tied to analyses/decisions; aggregates retain summaries.
- **Immutability requirements:** Immutable record; reclassification creates new regime_id.
- **Versioning:** method_version + model_version; UNKNOWN is a first-class value.

#### Strategy
- **Purpose:** Stable identity and metadata for a strategy across versions.
- **Primary key:** strategy_id
- **Important fields:** name, slug, family, description, owner, asset_classes_supported[], timeframes_supported[], status, created_at, updated_at
- **Relationships:** 1→N StrategyVersion; 1→N Signal/TradePlan via version; 1→N StrategyExperiment.
- **Indexing considerations:** Unique(slug); index(family, status).
- **Retention:** Permanent.
- **Immutability requirements:** Identity stable; descriptive metadata changes audited.
- **Versioning:** All rule changes occur in StrategyVersion, never on Strategy identity.

#### StrategyVersion
- **Purpose:** Immutable, runnable version of a strategy's rules, parameters, dependencies, and risk profile.
- **Primary key:** strategy_version_id; natural unique(strategy_id, semver)
- **Important fields:** strategy_id, semver, lifecycle_state(production/candidate/deprecated/rejected), rule_spec_json, parameter_schema_json, defaults_json, feature_dependencies[], required_data, cost_model_ref, risk_profile_ref, code_commit, spec_hash, created_at, promoted_at, approved_by, approval_ref, notes
- **Relationships:** N→1 Strategy; 1→N StrategyExperiment/Signal/TradePlan; referenced by DecisionSnapshot.
- **Indexing considerations:** Unique(strategy_id, semver); index(lifecycle_state); unique(spec_hash).
- **Retention:** Permanent incl. rejected versions.
- **Immutability requirements:** Immutable once created; lifecycle state changes via separate audit/version events (or status table).
- **Versioning:** semver + spec_hash; promotion/rollback events, no in-place edits.

#### StrategyExperiment
- **Purpose:** A reproducible research/validation run for a strategy candidate or parameter set.
- **Primary key:** experiment_id (UUIDv7)
- **Important fields:** strategy_id, strategy_version_id, experiment_type, dataset_manifest_hash, split_manifest, parameters_json, cost_model_ref, seed, code_version, started_at_utc, completed_at_utc, status, metrics_json, equity_ref, trades_ref, sensitivity_json, monte_carlo_json, overfitting_diagnostics, reviewer, decision
- **Relationships:** N→1 StrategyVersion; links to backtest artifacts and dataset snapshots.
- **Indexing considerations:** index(strategy_id, created_at); index(status); index(dataset_manifest_hash).
- **Retention:** Permanent for promotion/rollback/audit; raw artifacts per storage policy.
- **Immutability requirements:** Completed manifest/results immutable; reruns create new experiment_id.
- **Versioning:** experiment schema version; config/dataset/code hashes recorded.

#### Signal
- **Purpose:** Stable identity and current head pointer for a published or draft trading signal.
- **Primary key:** signal_id (UUIDv7)
- **Important fields:** instrument_id, strategy_id, direction, timeframe, setup_type, current_version, current_status, current_published_version, dedupe_key, created_at, updated_at, origin(analysis/decision_id)
- **Relationships:** 1→N SignalVersion; N→1 instrument/strategy; 1→N TradePlan; 1→N virtual orders.
- **Indexing considerations:** Unique(dedupe_key); index(instrument_id, current_status); index(strategy_id, created_at).
- **Retention:** Permanent.
- **Immutability requirements:** Identity immutable; only head pointers/status cache may advance through versioned events; history lives in SignalVersion.
- **Versioning:** SignalVersion number + current head; optimistic concurrency.

#### SignalVersion
- **Purpose:** Immutable snapshot of one published/amended signal version and its evidence/status epoch.
- **Primary key:** signal_version_id; unique(signal_id, version_number)
- **Important fields:** signal_id, version_number, kind(DRAFT/CONFIRMED/AMENDMENT), status, direction, entry_type, entry_price, stop_loss, take_profits[], invalidation_conditions, expiration_at_utc, evidence_snapshot_id, decision_snapshot_id, strategy_version_id, risk_assessment_id, data_quality_state, confidence_components, published_at_utc, known_at_utc, amendment_reason, content_hash
- **Relationships:** N→1 Signal; links to snapshot/decision/risk; 1→N TradePlan/VirtualOrder.
- **Indexing considerations:** Unique(signal_id, version_number); index(status, published_at_utc); unique(content_hash).
- **Retention:** Permanent, immutable.
- **Immutability requirements:** Strictly append-only; status transitions recorded as SignalEvent or amendment, never update in place.
- **Versioning:** version_number + content_hash + previous_version_id.

#### TradePlan
- **Purpose:** User-reviewed plan that turns a signal into a concrete virtual/demo order proposal.
- **Primary key:** trade_plan_id (UUIDv7)
- **Important fields:** signal_id, signal_version_id, instrument_id, direction, strategy_id/version, timeframe, setup_type, entry_type, entry_price, stop_loss, take_profits[], position_size, risk_amount, risk_pct, estimated_costs_json, invalidation_conditions, evidence_snapshot_id, feed_id, account_id, created_at_utc, expires_at_utc, status, version, risk_assessment_id
- **Relationships:** N→1 SignalVersion; N→1 VirtualAccount; 1→N VirtualOrder; 1→1/0 RiskAssessment link.
- **Indexing considerations:** index(signal_id); index(account_id, status); index(expires_at_utc).
- **Retention:** Permanent linked to orders/trades.
- **Immutability requirements:** Draft editable with version increments; confirmed plan immutable; order references plan version hash.
- **Versioning:** version + content_hash; confirmed version locked.

#### RiskAssessment
- **Purpose:** Deterministic risk evaluation at a specific gate (publication or order) with policy/inputs/outcome.
- **Primary key:** risk_assessment_id (UUIDv7)
- **Important fields:** subject_type(signal/trade_plan/order), subject_id, gate, policy_version, account_id, inputs_json, calculations_json, outcome(PASS/WARNING/BLOCKED/UNKNOWN), rules_evaluated[], blocking_rules[], warning_rules[], data_quality_state, assessed_at_utc, known_at_utc, expires_at_utc, policy_hash
- **Relationships:** N→1 account; referenced by SignalVersion, TradePlan, VirtualOrder.
- **Indexing considerations:** index(subject_type, subject_id); index(account_id, assessed_at_utc); index(outcome).
- **Retention:** Permanent.
- **Immutability requirements:** Immutable; revalidation creates new assessment.
- **Versioning:** policy_version + inputs/calc hash.

#### VirtualAccount
- **Purpose:** Simulated account boundary for balances, positions, risk limits, and venue isolation.
- **Primary key:** account_id (UUIDv7)
- **Important fields:** owner_install_id, name, venue(FOT_VIRTUAL/BROKER_DEMO/READ_ONLY_VIEW), base_currency, starting_balance, balance, equity_cache, margin_used_cache, leverage_profile, cost_preset_id, status, created_at, reset_from_account_id, config_version
- **Relationships:** 1→N VirtualOrder/Position/Trade/Ledger entries; N→1 install.
- **Indexing considerations:** index(owner_install_id, venue, status); unique(owner_install_id, name, venue).
- **Retention:** Permanent for accounts with trades; resets clone/new account.
- **Immutability requirements:** Ledger entries immutable; balances derived or updated only via transactions; no destructive reset of history.
- **Versioning:** config_version; reset creates new account or version with audit.

#### VirtualOrder
- **Purpose:** Instruction to open/close/adjust a simulated or broker-demo position and its lifecycle state.
- **Primary key:** order_id (UUIDv7); idempotency_key unique
- **Important fields:** account_id, trade_plan_id, signal_version_id, instrument_id, venue, side, order_type, time_in_force, quantity, limit_price, stop_price, reduce_only, status, filled_quantity, remaining_quantity, avg_fill_price, expires_at_utc, created_at_utc, submitted_at_utc, closed_at_utc, idempotency_key, risk_assessment_id, model_config_hash, parent_order_id, reject_reason, version
- **Relationships:** N→1 account/trade plan/signal; 1→N VirtualExecution; 1→N child orders (SL/TP).
- **Indexing considerations:** Unique(idempotency_key); index(account_id, status); index(instrument_id, created_at_utc); index(trade_plan_id).
- **Retention:** Permanent.
- **Immutability requirements:** Events append-only; status is a projection; price/quantity amendments create versioned events.
- **Versioning:** event sequence + entity version; row-level projection rebuildable from events.

#### VirtualExecution
- **Purpose:** An actual simulated/demo fill (or partial fill) with price, quantity, costs, and model provenance.
- **Primary key:** execution_id (UUIDv7)
- **Important fields:** order_id, account_id, venue, fill_seq, quantity, price, bid_at_fill, ask_at_fill, price_source_feed_id, bar_or_tick_ref, fill_model_id, latency_ms, spread_cost, commission, slippage_cost, swap_cost, fees_json, executed_at_utc, known_at_utc, reported_at_utc, ambiguity_flag, external_broker_exec_id(nullable), raw_ref
- **Relationships:** N→1 VirtualOrder; triggers ledger entries/position events; included in VirtualTrade.
- **Indexing considerations:** Unique(order_id, fill_seq); index(account_id, executed_at_utc); partial unique(external_broker_exec_id) where not null.
- **Retention:** Permanent.
- **Immutability requirements:** Strictly immutable; corrections via reversal execution + audit.
- **Versioning:** fill_seq; model/config hash retained.

#### VirtualPosition
- **Purpose:** Current net exposure per account/instrument (and optionally strategy/plan) derived from executions.
- **Primary key:** position_id; natural unique(account_id, instrument_id, position_scope_key) when netting
- **Important fields:** account_id, instrument_id, venue, scope_key, net_quantity, avg_entry_price, realized_pnl, unrealized_pnl_cache, fees_paid, current_stop, current_targets[], break_even_applied, trailing_state, opened_at_utc, updated_at_utc, status(open/closed), version
- **Relationships:** N→1 account/instrument; derived from executions; 1→N position events; linked to virtual trades.
- **Indexing considerations:** Unique(account_id, instrument_id, scope_key); index(account_id, status).
- **Retention:** Closed positions retained; cache values rebuildable.
- **Immutability requirements:** Derived state; every change backed by immutable execution/order events.
- **Versioning:** projection version/event offset; rebuildable from ledger.

#### VirtualTrade
- **Purpose:** Closed round-trip (or assigned lot/trade unit) with entry/exit legs, costs, P&L, and decision links.
- **Primary key:** trade_id (UUIDv7)
- **Important fields:** account_id, instrument_id, venue, direction, strategy_id/version, signal_version_id, decision_snapshot_id, risk_assessment_id, opened_at_utc, closed_at_utc, entry_avg_price, exit_avg_price, quantity, gross_pnl, costs_json, net_pnl, r_multiple, mae, mfe, exit_reason, ambiguity_flags[], trade_review_id
- **Relationships:** N→1 account; references signal/decision/risk; 1→0..1 TradeReview; composed from position/order events.
- **Indexing considerations:** index(account_id, closed_at_utc); index(strategy_id, closed_at_utc); index(signal_version_id).
- **Retention:** Permanent.
- **Immutability requirements:** Immutable once closed; corrections create adjustment/correction record linked to original.
- **Versioning:** accounting schema version; adjustment_ref.

#### TradeReview
- **Purpose:** Structured post-trade review separating decision quality from outcome.
- **Primary key:** review_id (UUIDv7)
- **Important fields:** trade_id, signal_version_id, reviewer_type(user/system), decision_quality_score, component_scores_json, process_checklist_json, outcome_label(win/loss/breakeven), adherence_to_plan, lessons[], evidence_refs[], created_at_utc, updated_at_utc, version
- **Relationships:** 1→1 VirtualTrade; N→1 SignalVersion; links to MemoryRecord/AuditEvent.
- **Indexing considerations:** Unique(trade_id, version); index(created_at_utc).
- **Retention:** Permanent.
- **Immutability requirements:** Append versions; system and user reviews separated.
- **Versioning:** version + author; no overwrite of earlier review.

#### AIModel
- **Purpose:** Registry of AI models/versions and their capabilities/pricing metadata.
- **Primary key:** model_key; unique(provider_id, provider_model_id, model_version_or_snapshot)
- **Important fields:** provider_id, provider_model_id, display_name, model_version, modality[], supports_json_schema, supports_tools, supports_vision, context_window, max_output, pricing_ref, data_policy_class, status, discovered_at, metadata_source, last_verified_at
- **Relationships:** N→1 AIProvider; 1→N AIRequest/AgentRun.
- **Indexing considerations:** index(provider_id, status); index(capability tags).
- **Retention:** Permanent metadata history; dynamic pricing kept as versions.
- **Immutability requirements:** Capabilities discovered at time are versioned; don't retroactively change records of past calls.
- **Versioning:** model snapshot/version + metadata_version.

#### AIProvider
- **Purpose:** Registry/configuration record for an AI provider and its policy state.
- **Primary key:** provider_id
- **Important fields:** name, adapter_type, base_url_ref, auth_secret_ref(no secret value), data_policy_mode, allowed_tasks[], allowed_models[], status, budget_limit, created_at, updated_at
- **Relationships:** 1→N AIModel/AIRequest; referenced by routing policies.
- **Indexing considerations:** Unique(name); index(status).
- **Retention:** Permanent with policy history.
- **Immutability requirements:** Secret values never stored here; config changes audited and versioned.
- **Versioning:** config_version.

#### AIRequest
- **Purpose:** One provider API request/response record with validation, usage, latency, and data-handling metadata.
- **Primary key:** ai_request_id (UUIDv7)
- **Important fields:** provider_id, model_key, task_class, prompt_template_id/version, schema_version, request_hash, redacted_request_ref, response_hash, parsed_output_ref, validation_result, status(success/error/timeout/invalid), error_class, http_status, token_usage, cost_estimate, latency_ms, attempt, fallback_from_request_id, cache_hit, data_policy_mode, created_at_utc, completed_at_utc
- **Relationships:** N→1 provider/model; 1→0..1 AgentRun; referenced by DecisionSnapshot/AuditEvent.
- **Indexing considerations:** index(provider_id, created_at_utc); index(task_class, status); index(request_hash) for dedupe.
- **Retention:** Proposed 90 days for raw payloads / longer for decision-linked metadata; per D13-18.
- **Immutability requirements:** Immutable log record; redacted raw payload stored separately per policy.
- **Versioning:** schema/prompt versions; hash chain optional.

#### AgentRun
- **Purpose:** Execution record for one conceptual agent invocation or deterministic replacement within an analysis.
- **Primary key:** agent_run_id (UUIDv7)
- **Important fields:** analysis_id, decision_id(nullable), agent_role, mode(deterministic/statistical/local_model/cloud_vision/validation), input_refs[], output_ref, output_schema_version, status, started_at_utc, completed_at_utc, ai_request_ids[], code_version, evaluator_version, score, error_json, cost_estimate, latency_ms
- **Relationships:** N→1 AnalysisRecord/DecisionSnapshot; 1→N AIRequest; output referenced in hypotheses/evidence.
- **Indexing considerations:** index(analysis_id); index(agent_role, status); index(started_at_utc).
- **Retention:** Tied to decisions/replay; proposed permanent metadata.
- **Immutability requirements:** Completed run immutable; retries are new runs.
- **Versioning:** agent version/code version/evaluator version.

#### DecisionSnapshot
- **Purpose:** Immutable complete record of a Final Decision Engine output at a point in time.
- **Primary key:** decision_id (UUIDv7); unique(decision_hash)
- **Important fields:** instrument_id, timeframe, snapshot_id, analysis_id, regime_id, strategy_version_id, hypotheses_json, evidence_refs[], contradictions[], invalidation_conditions, expiry_conditions, decision(ENTER/WAIT/REJECT/NO_DECISION), reason_codes[], confidence_components_json, estimated_win_probability(nullable), probability_calibration_ref, risk_assessment_id, data_quality_state, decision_policy_version, code_version, created_at_utc, known_at_utc, decision_version, decision_hash
- **Relationships:** N→1 snapshot/analysis/strategy version; 1→N SignalVersion/TradePlan; referenced by replay/trades.
- **Indexing considerations:** index(instrument_id, created_at_utc); index(decision, decision_policy_version); unique(decision_hash).
- **Retention:** Permanent.
- **Immutability requirements:** Strictly immutable.
- **Versioning:** decision_version + hash + policy/code/agent versions.

#### MemoryRecord
- **Purpose:** Unified index for episodic, semantic, and strategy memories with promotion status and provenance.
- **Primary key:** memory_id (UUIDv7)
- **Important fields:** memory_type(episodic/semantic/strategy), title, summary, structured_payload, source_refs[], provenance_hash, support_count, contradicting_count, confidence_or_effect, uncertainty, status(candidate/validated/retired), valid_from/valid_to, created_at_utc, validated_by, version
- **Relationships:** N→1 source decisions/trades/experiments; links to AuditEvent.
- **Indexing considerations:** index(memory_type, status); full-text index on title/summary; index(valid_from, valid_to).
- **Retention:** Per D13-18; validated memories and audit-linked records retained.
- **Immutability requirements:** Append versions; AI cannot overwrite; retirement is a status event.
- **Versioning:** version + provenance_hash; promotion events audited.

#### AuditEvent
- **Purpose:** Tamper-evident append-only log of security, decision, trading, provider, config, and data events.
- **Primary key:** audit_event_id (UUIDv7); sequence per stream
- **Important fields:** occurred_at_utc, recorded_at_utc, actor_type/install_id/user_ref, action, entity_type, entity_id, before_hash, after_hash, details_redacted_json, request_id, ip_or_device_ref(optional), prev_hash, event_hash, schema_version
- **Relationships:** Polymorphic references to all entities; grouped into streams (per install/account/decision).
- **Indexing considerations:** BRIN(occurred_at_utc); index(entity_type, entity_id); unique(event_hash); index(stream_id, sequence).
- **Retention:** Per policy; proposed minimum lifetime of product for critical events.
- **Immutability requirements:** Strictly append-only, hash-chained; no update/delete except approved cryptographic archive procedure.
- **Versioning:** event schema_version; hash chain prev_hash.

#### Notification
- **Purpose:** User-facing alert/notification record and delivery state.
- **Primary key:** notification_id (UUIDv7)
- **Important fields:** install_id, channel(in_app/local/push/email...), rule_id, entity_type/entity_id, title, body_redacted, created_at_utc, scheduled_for_utc, sent_at_utc, delivered_at_utc, read_at_utc, status, failure_reason, dedupe_key, deep_link, payload_minimal_json
- **Relationships:** N→1 alert rule (supporting table)/signal/risk; delivery logs.
- **Indexing considerations:** index(install_id, created_at_utc); index(status); unique(dedupe_key, channel).
- **Retention:** Proposed 90 days delivery log; user-visible read history 180 days; per D13-18.
- **Immutability requirements:** Immutable event/attempt; read state is a separate user event.
- **Versioning:** not needed beyond schema; attempts append logs.

#### BrokerConnection
- **Purpose:** A permitted broker session bound to an install, with mode, scopes, health, and no live-trading capability.
- **Primary key:** broker_connection_id (UUIDv7)
- **Important fields:** install_id, broker_id, mode(READ_ONLY/DEMO), account_ref_masked, credential_ref(secret-manager key, never secret), scopes[], status, health, last_connected_at_utc, last_sync_at_utc, token_expires_at_utc, rate_limit_state, created_at_utc, revoked_at_utc, config_version
- **Relationships:** N→1 install; 1→N BrokerCapability snapshot; 1→N broker-sourced read models/audit events.
- **Indexing considerations:** index(install_id, broker_id, mode); index(status); unique(install_id, broker_id, mode, account_ref_masked) for active.
- **Retention:** Connection metadata/audit permanent; revoked credential purged from secret manager.
- **Immutability requirements:** Mode/scopes cannot be widened in place; new consent creates new version/connection.
- **Versioning:** config_version + consent event; audit chain.

#### BrokerCapability
- **Purpose:** Declared and discovered capability set for a broker adapter/connection at a point in time.
- **Primary key:** capability_id (UUIDv7); unique(broker_id, adapter_version, capability_set_hash)
- **Important fields:** broker_id, adapter_version, declared_capabilities_json, discovered_capabilities_json, differences_json, environment(READ_ONLY/DEMO), read_only_proven, demo_order_supported, verified_at_utc, verification_notes, effective_from, status
- **Relationships:** N→1 broker registry/connection; used by capability gate and UI.
- **Indexing considerations:** index(broker_id, environment, status); unique(capability_set_hash).
- **Retention:** Permanent versions.
- **Immutability requirements:** Immutable snapshot per verification; new discovery creates new record.
- **Versioning:** adapter_version + verification version.


### 9.2.2 Supporting tables (not in the required 32, needed for completeness)

| Table | Purpose | Key fields / notes |
|---|---|---|
| `ProviderFeed` | One subscribable feed from a provider (identity, asset class, entitlement, real-time/delayed, status) | `feed_id`, `provider_id`, `external_feed_ref`, `entitlement_state`, `licence_id`, `capabilities`, `status` |
| `ProviderInstrumentMapping` | Maps provider symbol to canonical instrument, effective dates, precision/scale | `instrument_id`, `provider_id`, `feed_id`, `original_symbol`, `price_scale`, `tick_size_override`, `effective_from/to`, `version` |
| `RawIngestPayload` | Immutable raw vendor payload (or object-store ref) with hash/time | `raw_id`, `feed_id`, `provider_id`, `received_at_utc`, `payload_ref`, `payload_hash`, `content_type`, `parse_status` |
| `SignalEvent` | Append-only signal status/amendment event stream | `signal_event_id`, `signal_id`, `version_number`, `event_type`, `from_status`, `to_status`, `occurred_at_utc`, `known_at_utc`, `actor`, `reason`, `rule_id`, `prev_event_hash`, `event_hash` |
| `VirtualLedgerEntry` | Double-entry-style simulated ledger (cash, position cost, fees, swap, realized P&L, reserves) | `entry_id`, `account_id`, `execution_id`, `entry_type`, `account_code`, `amount`, `currency`, `position_lot_ref`, `occurred_at_utc`, `reversal_of` |
| `PositionEvent` | Position lifecycle events (open, partial close, stop change, close) | `position_event_id`, `position_id`, `event_type`, `execution_id`, `quantity_delta`, `price`, `realized_pnl_delta`, `occurred_at_utc`, `metadata` |
| `NotificationRule` | User alert rules and channel preferences | `rule_id`, `install_id`, `condition`, `instrument_id`, `channel`, `quiet_hours`, `enabled`, `version` |
| `NotificationDeliveryAttempt` | Append-only push/email delivery attempts | `attempt_id`, `notification_id`, `channel`, `attempt_no`, `provider_message_id`, `status`, `error_class`, `attempted_at_utc` |
| `InstallIdentity` | Silent install credential metadata and scopes | `install_id`, `public_key_ref`, `status`, `scopes`, `attestation_state`, `created_at_utc`, `revoked_at_utc`, `last_seen_at_utc` |
| `SyncCursor` | Per-install per-collection sync progress/version | `install_id`, `collection`, `cursor`, `last_synced_at_utc`, `schema_version` |
| `PolicyVersion` | Versioned risk/decision/retention/provider-activation/kill-switch policies | `policy_id`, `policy_type`, `version`, `spec_json`, `spec_hash`, `effective_from_utc`, `approved_by`, `status` |
| `KillSwitchState` | Current and historical switch state | `switch_id`, `scope`, `enabled`, `reason`, `changed_by`, `changed_at_utc`, `audit_event_id` |
| `PromptTemplate` | Versioned prompt template/hash/schema association | `prompt_id`, `agent_role`, `version`, `template_ref`, `template_hash`, `schema_version`, `status`, `evaluation_ref` |
| `BackupManifest` | Contents, hashes, schema versions, encryption metadata of a backup | `backup_id`, `install_id/scope`, `created_at_utc`, `schema_version`, `object_refs[]`, `manifest_hash`, `key_ref`, `restore_tested_at_utc` |

### 9.2.3 Entity relationship overview (simplified)

```mermaid
erDiagram
    MARKET_INSTRUMENT ||--o{ CANDLE : has
    MARKET_INSTRUMENT ||--o{ TICK : has
    MARKET_INSTRUMENT ||--o{ MARKET_DATA_SNAPSHOT : captured_in
    DATA_PROVIDER ||--o{ CANDLE : supplies
    DATA_PROVIDER ||--o{ TICK : supplies
    DATA_PROVIDER ||--o{ MARKET_DATA_SNAPSHOT : manifests
    MARKET_INSTRUMENT ||--o{ MARKET_SESSION : calendar
    MARKET_DATA_SNAPSHOT ||--o{ DATA_QUALITY_EVENT : records
    MARKET_DATA_SNAPSHOT ||--o{ ANALYSIS_RECORD : inputs
    MARKET_REGIME ||--o{ ANALYSIS_RECORD : classifies
    STRATEGY ||--o{ STRATEGY_VERSION : versions
    STRATEGY_VERSION ||--o{ STRATEGY_EXPERIMENT : tested_by
    STRATEGY_VERSION ||--o{ SIGNAL_VERSION : produces
    STRATEGY_VERSION ||--o{ DECISION_SNAPSHOT : selected_for
    ANALYSIS_RECORD ||--o{ DECISION_SNAPSHOT : precedes
    DECISION_SNAPSHOT ||--o{ SIGNAL_VERSION : leads_to
    SIGNAL ||--o{ SIGNAL_VERSION : versions
    SIGNAL_VERSION ||--o{ TRADE_PLAN : planned_as
    RISK_ASSESSMENT ||--o{ SIGNAL_VERSION : gates
    RISK_ASSESSMENT ||--o{ TRADE_PLAN : gates
    RISK_ASSESSMENT ||--o{ VIRTUAL_ORDER : gates
    VIRTUAL_ACCOUNT ||--o{ VIRTUAL_ORDER : receives
    TRADE_PLAN ||--o{ VIRTUAL_ORDER : executes_as
    VIRTUAL_ORDER ||--o{ VIRTUAL_EXECUTION : fills
    VIRTUAL_ACCOUNT ||--o{ VIRTUAL_POSITION : holds
    VIRTUAL_POSITION ||--o{ VIRTUAL_TRADE : closes_into
    VIRTUAL_TRADE ||--o| TRADE_REVIEW : reviewed_by
    AI_PROVIDER ||--o{ AIMODEL : hosts
    AIMODEL ||--o{ AI_REQUEST : executes
    AI_REQUEST ||--o{ AGENT_RUN : logged_in
    ANALYSIS_RECORD ||--o{ AGENT_RUN : runs
    DECISION_SNAPSHOT ||--o{ AGENT_RUN : references
    DECISION_SNAPSHOT ||--o{ MEMORY_RECORD : produces
    VIRTUAL_TRADE ||--o{ MEMORY_RECORD : episode
    INSTALL_IDENTITY ||--o{ BROKER_CONNECTION : owns
    BROKER_CONNECTION ||--o{ BROKER_CAPABILITY : declares
    AUDIT_EVENT }o--|| SIGNAL_VERSION : audits
    AUDIT_EVENT }o--|| VIRTUAL_ORDER : audits
    AUDIT_EVENT }o--|| DECISION_SNAPSHOT : audits
    NOTIFICATION }o--|| SIGNAL_VERSION : alerts_on
```

> The ER diagram is a simplified relationship view, not a complete column-level schema. `SignalEvent`, `VirtualLedgerEntry`, `PositionEvent`, `ProviderFeed`, `InstallIdentity`, and `PolicyVersion` are supporting tables defined in §9.2.2 and are omitted from the diagram to keep it readable.

## 9.3 Provenance and lineage

### 9.3.1 Lineage chain

```mermaid
flowchart LR
    RAW["RawIngestPayload<br/>hash + received_at"] --> CAN["Canonical Candle / Tick / Snapshot<br/>feed + revision + known_at"]
    CAN --> AN["AnalysisRecord<br/>feature/detector versions + result hash"]
    AN --> DEC["DecisionSnapshot<br/>policy + evidence + model run hashes"]
    DEC --> SIG["SignalVersion<br/>content hash + risk assessment"]
    SIG --> PLAN["TradePlan<br/>confirmed version hash"]
    PLAN --> ORD["VirtualOrder<br/>event stream + idempotency key"]
    ORD --> EXE["VirtualExecution<br/>fill model + price source + costs"]
    EXE --> TRD["VirtualTrade<br/>ledger-linked"]
    TRD --> REV["TradeReview<br/>process score vs outcome"]
    REV --> MEM["MemoryRecord / StrategyExperiment<br/>candidate evidence"]
```

### 9.3.2 Provenance rules

- A derived record must store `inputs_hash` and explicit references to the input snapshot/IDs. A missing input reference makes the record invalid for promotion/replay.
- AI runs store both `inputs_hash` and `response_hash`; the parsed/validated output links to the `AgentRun`; the model/prompt/schema versions are recorded.
- Backtest/experiment results link dataset manifest, code commit, strategy version, cost/fill model, split manifest, and seed.
- Hashes use SHA-256 (or an approved stronger hash); canonical serialization rules are fixed per schema version. Signing/hash-chaining the audit log adds tamper evidence (not a substitute for access control).
- No raw provider payload is mutated; parsers write new canonical records and a `parse_status`.

## 9.4 Immutability, event sourcing, and versioning

### 9.4.1 Event-sourced aggregates

The following aggregates use append-only event streams with rebuildable projections:

- `Signal` (head + versions + `SignalEvent`)
- `VirtualAccount` (ledger entries, positions)
- `VirtualOrder` (order events + executions)
- `VirtualTrade` (position/trade events + review)
- `DecisionSnapshot` (immutable sealed record)
- `AuditEvent` (hash-chained log)
- `DataQualityEvent`
- `StrategyVersion` lifecycle/promotion events (version record immutable; state changes via audited events or status table)

**Projection rules:** current-state tables (e.g., `signal.current_status`, `virtual_position`) are caches. Every write is transactional with its event(s); if a projection is lost, it can be rebuilt. Projections include an `event_offset`/version for consistency checks.

### 9.4.2 Versioning rules

| Object | Versioning | Amendment behavior |
|---|---|---|
| Market data | Revision per candle/tick; snapshot manifest hash | New revision links prior; closed values not overwritten |
| Strategy | Strategy identity + semantic version + spec hash | New version; never edit a published version |
| Policy (risk/decision/retention) | Policy version + hash + effective time | New version; past assessments retain old version ID |
| Prompt/schema/model | Version/hash + provider model snapshot | New run records new versions; old runs unchanged |
| Signal | SignalVersion number + content hash | New version/amendment event; prior version immutable |
| TradePlan | Draft versions; confirmed version hash | Edits create new draft version; confirmed plan locked |
| RiskAssessment | Immutable record | Revalidation creates a new assessment |
| Order/Execution | Event sequence + entity version | Amendments are events; corrections via reversal execution, not edit |
| Memory | Version + provenance hash/status | Promotion/retirement events; no AI overwrite |
| Schema | `schema_version` on records/messages | Expand/contract migrations; old readers/writers tolerated during rollout |

### 9.4.3 Database enforcement

- Application DB roles: append-only tables have `INSERT`/`SELECT` for app roles, not `UPDATE`/`DELETE`; retention jobs use a separate audited role/procedure.
- Unique constraints for idempotency keys, `(instrument, feed, timeframe, open_time, revision)`, signal version numbers, execution fill sequence, audit event hash.
- No destructive cascade from user-facing deletes to immutable financial history; use status/retention workflows.
- Row-level security or equivalent install-scoping must be tested; object IDs alone never authorize access.
- Integrity checks: FK validity, ledger sum checks (debits = credits), event/projection offsets, audit hash chain, backup hash verification.

## 9.5 Time model

### 9.5.1 Timestamp semantics

| Timestamp | Meaning | Example |
|---|---|---|
| `event_time_utc` / `open_time_utc` / `close_time_utc` | When the market event happened / bar opens/closes | A 1-minute bar starts at 10:00:00Z and closes at 10:01:00Z |
| `known_at_utc` | When FOT could first have known the fact/revision | A feed delivers the bar at 10:01:02Z ⇒ known_at = 10:01:02Z |
| `received_at_utc` / `ingested_at_utc` | When FOT's system received/processed the record | 10:01:02.120Z |
| `recorded_at_utc` | When a decision/event/audit record was written | 10:01:03Z |
| `as_of_utc` | Cutoff of a snapshot/replay decision | 10:01:03Z |

**Rule:** K-line/candle data is usable only when closed and known at the decision cutoff. If a bar's close time is 10:01:00Z but the feed only delivered it at 10:01:05Z, a decision at 10:01:03Z cannot use it.

### 9.5.2 Bitemporal as-of queries

- Historical decisions and backtests use `known_at_utc <= as_of_utc` (and revision selection as of that time) plus `event_time_utc <= as_of_utc` as required by the domain.
- Revisions after the cutoff are invisible to that replay, even though they exist now.
- The latest view uses the newest revision by known-at/version; the replay view uses the revision known at cutoff.
- Database tables keep both event time and known-at indexes; as-of queries need both for performance/correctness.

### 9.5.3 Display and clocks

- Display timezone is a user setting (IANA ID, e.g., `Asia/Kolkata`). Market calendars stay in exchange/session timezone and convert to UTC for computation.
- The backend uses synchronized server time (NTP/cloud clock). Android sends its clock estimate where needed; decisions use server `known_at`.
- Clock skew beyond a configured threshold (for example 30 seconds) marks client timestamps untrusted for safety-critical ordering and warns the user.
- DST/holiday changes come from a versioned calendar; a backtest pins the calendar version.

## 9.6 Retention, migrations, backups, and deletion

### 9.6.1 Proposed retention defaults (UNDECIDED — D13-18)

All values below are proposals for review, not approved policy. Provider licences can shorten or extend them.

| Data | Hot store | Archive / total | Notes |
|---|---|---|---|
| Raw ticks/quotes | 12 months (if licensed) | Cold archive per licence (optional) | Disable if feed doesn't license storage; large cost driver |
| 1-minute candles and higher | Per licence; often product lifetime for curated data | Object-storage Parquet partitioned by feed/instrument/time | Derived timeframes rebuildable; revisions retained |
| Snapshots/analyses/decisions/signals/risk/orders/trades/reviews/audit | Product lifetime | Encrypted backup archive | Needed for replay/audit; access controls; privacy deletion where applicable |
| Raw AI request/response payloads | 90 days (redacted) | Decision-linked metadata retained with decision | Redacted; raw payload access restricted |
| Telemetry/logs | 14–30 days (redacted) | Per observability policy | No secrets; crash data per provider terms |
| Notifications | 30–90 days delivery log | Read history 180 days | Minimal payload; user-clearable |
| User exports/backups | Latest N + daily 30-day versioning (proposed) | Encrypted | Restore tests quarterly/semiannual |

**Retention mechanics:** TTL/lifecycle jobs run under a separate role; they never run on immutable audit/ledger rows without policy/legal basis. Deletion requests are recorded (what was deleted, scope, date), and records under legal/audit hold are excluded with a reason. Provider-licence expiry can force deletion/disablement of affected datasets; the system records the licence event.

### 9.6.2 Partitioning and indexing

- Partition large time-series and event tables by time (monthly/weekly for ticks, monthly for candles, monthly for events) with BRIN or time indexes. Keep `feed_id`/`instrument_id` in partition keys where query patterns justify it.
- Indexes follow access paths: latest-by-instrument/time, as-of/known-at, status queues, idempotency keys, dedupe keys, install-scoped lists.
- Object storage uses date/feed/instrument partitions and a manifest/hash catalog; avoid unbounded directory listings.
- Revisit TimescaleDB/columnar stores only after measured query/storage pain; do not add a second database prematurely.

### 9.6.3 Migrations

1. **Schema registry** and migration version table; every migration is forward-only for production with a tested rollback/roll-forward plan.
2. **Expand/contract:** add nullable columns/tables, dual-write/backfill, verify, then remove old paths in a later release. No destructive change in the same deployment as code that still reads old shape.
3. **Android Room migrations:** exported schema JSON checked into VCS; migration tests for every version path; destructive fallback allowed only for rebuildable caches, never for outbox/drawings without user warning/backup.
4. **Contract tests:** old and new schema fixtures; workers/API during rolling deploy; API major version bump for breaking external changes.
5. **Backfills** run as idempotent jobs with progress checkpoints, rate limits, and audit; backfilled values are new revisions, not silent edits.

### 9.6.4 Backup and restore

- **Backend:** encrypted backups + WAL archive/PITR for PostgreSQL; object-store versioning/lifecycle; backup manifest records schema version, object hashes, encryption key reference, and creation time. Restore drills verify row/hash integrity, audit chain, and idempotency. Secrets are backed up only in the secret manager's own protected process, never in app-level dumps.
- **Android:** local non-secret data may use encrypted user-initiated export; Auto Backup/device transfer must exclude credential files/ciphertext, FCM registration, and secrets. Backup restore explains what cannot be restored without the original Keystore key.
- **Proposed targets (not approved):** backend RPO ≤ 15 minutes for committed event data, RTO ≤ 4 hours; Android RPO = last successful sync/export, restore immediate from backup. Confirm with the user before relying on them.
- Backups are tested by restore, not by "backup job succeeded": AT-24 passes only when hashes, audit chain, and secret exclusion are verified.

### 9.6.5 Data licensing and export governance

- Each feed/dataset has `licence_ref`, `export_policy`, `retention_policy`, `display_policy`, and `derived_data_policy`.
- Export APIs check policy before returning raw/derived data. Chart/table exports mark the feed and may be restricted or aggregated.
- Provider expiry/termination triggers review of stored data, derived datasets, and user access; the audit log records the action.
- Account deletion/user data export flows respect audit retention and licence requirements; they do not rewrite immutable financial records except via approved retention procedure.

## 9.7 P1 acceptance criteria for D09

- All 32 required entities are specified with purpose, primary key, fields, relationships, indexing, retention, immutability, and versioning.
- Supporting tables needed for the event model, sync, ledger, policies, and notifications are identified.
- Time is stored in UTC with event-time/known-at semantics and display timezone conversion.
- Immutability, append-only events, hash chains, provenance, and versioning are defined.
- Migrations, backup/restore, retention/deletion, and licence governance are specified.
- No AI or normal application path can silently rewrite historical records.
- Retention and backup targets that need approval remain marked UNDECIDED/proposed.
