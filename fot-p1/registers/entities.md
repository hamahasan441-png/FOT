# Appendix — Entity Catalogue (32 required entities)

## MarketInstrument

- **Purpose:** Canonical identity and contract metadata for every tradable or analytical instrument.
- **Primary key:** instrument_id (UUIDv7)
- **Important fields:** canonical_symbol, display_name, asset_class, exchange_or_venue, quote_currency, base_currency, tick_size, price_precision, lot_or_contract_size, min_size, tick_value, trading_calendar_id, status, metadata_version, created_at, updated_at
- **Relationships:** 1→N Candle/Tick/Snapshot; N↔N DataProvider via ProviderInstrumentMapping; 1→N VirtualOrder/Position; referenced by Signal, TradePlan, StrategyVersion coverage.
- **Indexing considerations:** Unique(canonical_symbol, exchange_or_venue); index(asset_class, status); GIN/trigram on display_name for search.
- **Retention:** Permanent; superseded metadata kept as versions.
- **Immutability requirements:** Identity immutable; metadata changes are versioned, never overwritten.
- **Versioning:** metadata_version + effective_from/effective_to; broker/provider mappings versioned separately.

## DataProvider

- **Purpose:** Registry of market-data, broker-data, and historical-data sources and their licences/entitlements.
- **Primary key:** provider_id
- **Important fields:** name, provider_type, adapter_id, base_urls, licence_ref, entitlement_notes, asset_classes, status, created_at, updated_at
- **Relationships:** 1→N ProviderFeed; 1→N Candle/Tick/Snapshot via feed; 1→N DataQualityEvent; 1→N BrokerConnection where applicable.
- **Indexing considerations:** Unique(name, provider_type); index(status).
- **Retention:** Permanent with licence history.
- **Immutability requirements:** No hard delete; status changes and licence amendments audited.
- **Versioning:** config_version; licence_ref changes create new audit event.

## MarketDataSnapshot

- **Purpose:** Point-in-time manifest of the market data and quality state visible to an analysis or decision.
- **Primary key:** snapshot_id (UUIDv7)
- **Important fields:** instrument_id, as_of_utc, known_at_utc, feeds[], timeframes[], data_revision_hashes[], quality_score, quality_state, freshness_ms, gaps[], manifest_hash, created_at
- **Relationships:** N→1 instrument; referenced by AnalysisRecord, DecisionSnapshot, Signal, StrategyExperiment, backtests.
- **Indexing considerations:** index(instrument_id, as_of_utc); unique(manifest_hash).
- **Retention:** Per audit/retention policy; at least as long as dependent decisions/signals.
- **Immutability requirements:** Immutable once sealed; content-addressed.
- **Versioning:** New snapshot for any new data/revision; never mutated.

## Candle

- **Purpose:** Canonical OHLCV bar per instrument/feed/timeframe/open time with revision support.
- **Primary key:** candle_id (UUIDv7); natural unique key (instrument_id, feed_id, timeframe, open_time_utc, revision)
- **Important fields:** instrument_id, feed_id, provider_id, timeframe, open_time_utc, close_time_utc, open, high, low, close (decimal strings), volume, volume_unit, original_symbol, source_record_ref, ingestion_time_utc, known_at_utc, revision, is_closed, validation_status, quality_flags
- **Relationships:** N→1 instrument/feed; parent raw payload; used by indicators/strategies/backtests.
- **Indexing considerations:** Unique(instrument_id, feed_id, timeframe, open_time_utc, revision); index(instrument_id, timeframe, close_time_utc); BRIN/time index on open_time_utc; partial index is_closed.
- **Retention:** Per provider licence/D13-18; proposed 1m and higher retained per licence, raw ticks separate.
- **Immutability requirements:** Closed/reported values immutable; corrections inserted as new revision referencing prior candle_id.
- **Versioning:** revision integer + supersedes_candle_id + revision_reason.

## Tick

- **Purpose:** Canonical tick/trade/quote event for microstructure and precise simulation where licensed.
- **Primary key:** tick_id (UUIDv7); dedupe_key(provider_id, feed_id, instrument_id, source_time_utc, sequence, type)
- **Important fields:** instrument_id, feed_id, provider_id, event_type(trade/quote/bid/ask), source_time_utc, ingestion_time_utc, known_at_utc, bid, ask, last, bid_size, ask_size, trade_size, sequence, source_record_ref, validation_status, raw_payload_hash
- **Relationships:** N→1 instrument/feed; aggregated into candles/snapshots; used by virtual fills and microstructure.
- **Indexing considerations:** BRIN(source_time_utc); index(instrument_id, feed_id, source_time_utc); unique dedupe_key.
- **Retention:** Per licence; proposed 12 months hot + licensed cold archive.
- **Immutability requirements:** Append-only; corrected provider records create a new revision event, never delete raw.
- **Versioning:** revision/supersedes_tick_id for provider corrections; raw hash retained.

## MarketSession

- **Purpose:** Versioned trading sessions, holidays, and daylight-saving-aware market hours.
- **Primary key:** session_id
- **Important fields:** calendar_id, instrument_or_venue, timezone_iana, session_type, open_local, close_local, days_of_week, holiday_ref, effective_from, effective_to, version
- **Relationships:** N→1 MarketInstrument/Venue calendar; used by candle validation, Risk Engine, charts, backtests.
- **Indexing considerations:** index(calendar_id, effective_from); unique(calendar_id, session_type, effective_from, version).
- **Retention:** Permanent historical versions.
- **Immutability requirements:** Published versions immutable; new version for rule changes.
- **Versioning:** version + effective range; decisions/backtests pin calendar version.

## DataQualityEvent

- **Purpose:** Auditable record of gaps, duplicates, stale feeds, revisions, rejects, and quality-state changes.
- **Primary key:** dq_event_id (UUIDv7)
- **Important fields:** instrument_id, feed_id, event_type, severity, detected_at_utc, window_start_utc, window_end_utc, details_json, quality_score_before, quality_score_after, source_record_ref, resolved_at_utc, resolution_note
- **Relationships:** N→1 instrument/feed; linked to snapshot/candle/tick; surfaced in charts and audits.
- **Indexing considerations:** index(instrument_id, detected_at_utc); index(feed_id, severity, resolved_at_utc).
- **Retention:** Permanent audit; or per D13-18.
- **Immutability requirements:** Append-only; resolution is a new event or immutable update with audit.
- **Versioning:** Event schema version; corrections are new linked events.

## AnalysisRecord

- **Purpose:** One versioned market-intelligence run for an instrument/timeframe/regime: features, detectors, hypotheses, and evidence.
- **Primary key:** analysis_id (UUIDv7)
- **Important fields:** instrument_id, snapshot_id, timeframe, analysis_type, feature_set_version, detector_versions[], regime_id, hypotheses_json, evidence_refs[], data_quality_state, status, started_at_utc, completed_at_utc, code_version, config_hash, result_hash
- **Relationships:** N→1 snapshot/regime; 1→N hypotheses via JSON/evidence refs; referenced by DecisionSnapshot, Signal, StrategyExperiment.
- **Indexing considerations:** index(instrument_id, completed_at_utc); index(snapshot_id); unique(result_hash).
- **Retention:** At least lifetime of dependent decisions/signals; proposed permanent derived record.
- **Immutability requirements:** Sealed result immutable; rerun produces new analysis_id.
- **Versioning:** feature/detector/code/config versions recorded; result_hash content address.

## MarketRegime

- **Purpose:** Regime classification instance with probabilities/labels and UNKNOWN support.
- **Primary key:** regime_id (UUIDv7)
- **Important fields:** instrument_id, timeframe, snapshot_id, regime_label, probabilities_json, volatility_bucket, trend_score, range_score, session_context, method_version, confidence, classified_at_utc, known_at_utc, valid_until_utc
- **Relationships:** N→1 snapshot; 1→N AnalysisRecord/StrategyEligibility/DecisionSnapshot.
- **Indexing considerations:** index(instrument_id, timeframe, classified_at_utc); index(regime_label).
- **Retention:** Tied to analyses/decisions; aggregates retain summaries.
- **Immutability requirements:** Immutable record; reclassification creates new regime_id.
- **Versioning:** method_version + model_version; UNKNOWN is a first-class value.

## Strategy

- **Purpose:** Stable identity and metadata for a strategy across versions.
- **Primary key:** strategy_id
- **Important fields:** name, slug, family, description, owner, asset_classes_supported[], timeframes_supported[], status, created_at, updated_at
- **Relationships:** 1→N StrategyVersion; 1→N Signal/TradePlan via version; 1→N StrategyExperiment.
- **Indexing considerations:** Unique(slug); index(family, status).
- **Retention:** Permanent.
- **Immutability requirements:** Identity stable; descriptive metadata changes audited.
- **Versioning:** All rule changes occur in StrategyVersion, never on Strategy identity.

## StrategyVersion

- **Purpose:** Immutable, runnable version of a strategy's rules, parameters, dependencies, and risk profile.
- **Primary key:** strategy_version_id; natural unique(strategy_id, semver)
- **Important fields:** strategy_id, semver, lifecycle_state(production/candidate/deprecated/rejected), rule_spec_json, parameter_schema_json, defaults_json, feature_dependencies[], required_data, cost_model_ref, risk_profile_ref, code_commit, spec_hash, created_at, promoted_at, approved_by, approval_ref, notes
- **Relationships:** N→1 Strategy; 1→N StrategyExperiment/Signal/TradePlan; referenced by DecisionSnapshot.
- **Indexing considerations:** Unique(strategy_id, semver); index(lifecycle_state); unique(spec_hash).
- **Retention:** Permanent incl. rejected versions.
- **Immutability requirements:** Immutable once created; lifecycle state changes via separate audit/version events (or status table).
- **Versioning:** semver + spec_hash; promotion/rollback events, no in-place edits.

## StrategyExperiment

- **Purpose:** A reproducible research/validation run for a strategy candidate or parameter set.
- **Primary key:** experiment_id (UUIDv7)
- **Important fields:** strategy_id, strategy_version_id, experiment_type, dataset_manifest_hash, split_manifest, parameters_json, cost_model_ref, seed, code_version, started_at_utc, completed_at_utc, status, metrics_json, equity_ref, trades_ref, sensitivity_json, monte_carlo_json, overfitting_diagnostics, reviewer, decision
- **Relationships:** N→1 StrategyVersion; links to backtest artifacts and dataset snapshots.
- **Indexing considerations:** index(strategy_id, created_at); index(status); index(dataset_manifest_hash).
- **Retention:** Permanent for promotion/rollback/audit; raw artifacts per storage policy.
- **Immutability requirements:** Completed manifest/results immutable; reruns create new experiment_id.
- **Versioning:** experiment schema version; config/dataset/code hashes recorded.

## Signal

- **Purpose:** Stable identity and current head pointer for a published or draft trading signal.
- **Primary key:** signal_id (UUIDv7)
- **Important fields:** instrument_id, strategy_id, direction, timeframe, setup_type, current_version, current_status, current_published_version, dedupe_key, created_at, updated_at, origin(analysis/decision_id)
- **Relationships:** 1→N SignalVersion; N→1 instrument/strategy; 1→N TradePlan; 1→N virtual orders.
- **Indexing considerations:** Unique(dedupe_key); index(instrument_id, current_status); index(strategy_id, created_at).
- **Retention:** Permanent.
- **Immutability requirements:** Identity immutable; only head pointers/status cache may advance through versioned events; history lives in SignalVersion.
- **Versioning:** SignalVersion number + current head; optimistic concurrency.

## SignalVersion

- **Purpose:** Immutable snapshot of one published/amended signal version and its evidence/status epoch.
- **Primary key:** signal_version_id; unique(signal_id, version_number)
- **Important fields:** signal_id, version_number, kind(DRAFT/CONFIRMED/AMENDMENT), status, direction, entry_type, entry_price, stop_loss, take_profits[], invalidation_conditions, expiration_at_utc, evidence_snapshot_id, decision_snapshot_id, strategy_version_id, risk_assessment_id, data_quality_state, confidence_components, published_at_utc, known_at_utc, amendment_reason, content_hash
- **Relationships:** N→1 Signal; links to snapshot/decision/risk; 1→N TradePlan/VirtualOrder.
- **Indexing considerations:** Unique(signal_id, version_number); index(status, published_at_utc); unique(content_hash).
- **Retention:** Permanent, immutable.
- **Immutability requirements:** Strictly append-only; status transitions recorded as SignalEvent or amendment, never update in place.
- **Versioning:** version_number + content_hash + previous_version_id.

## TradePlan

- **Purpose:** User-reviewed plan that turns a signal into a concrete virtual/demo order proposal.
- **Primary key:** trade_plan_id (UUIDv7)
- **Important fields:** signal_id, signal_version_id, instrument_id, direction, strategy_id/version, timeframe, setup_type, entry_type, entry_price, stop_loss, take_profits[], position_size, risk_amount, risk_pct, estimated_costs_json, invalidation_conditions, evidence_snapshot_id, feed_id, account_id, created_at_utc, expires_at_utc, status, version, risk_assessment_id
- **Relationships:** N→1 SignalVersion; N→1 VirtualAccount; 1→N VirtualOrder; 1→1/0 RiskAssessment link.
- **Indexing considerations:** index(signal_id); index(account_id, status); index(expires_at_utc).
- **Retention:** Permanent linked to orders/trades.
- **Immutability requirements:** Draft editable with version increments; confirmed plan immutable; order references plan version hash.
- **Versioning:** version + content_hash; confirmed version locked.

## RiskAssessment

- **Purpose:** Deterministic risk evaluation at a specific gate (publication or order) with policy/inputs/outcome.
- **Primary key:** risk_assessment_id (UUIDv7)
- **Important fields:** subject_type(signal/trade_plan/order), subject_id, gate, policy_version, account_id, inputs_json, calculations_json, outcome(PASS/WARNING/BLOCKED/UNKNOWN), rules_evaluated[], blocking_rules[], warning_rules[], data_quality_state, assessed_at_utc, known_at_utc, expires_at_utc, policy_hash
- **Relationships:** N→1 account; referenced by SignalVersion, TradePlan, VirtualOrder.
- **Indexing considerations:** index(subject_type, subject_id); index(account_id, assessed_at_utc); index(outcome).
- **Retention:** Permanent.
- **Immutability requirements:** Immutable; revalidation creates new assessment.
- **Versioning:** policy_version + inputs/calc hash.

## VirtualAccount

- **Purpose:** Simulated account boundary for balances, positions, risk limits, and venue isolation.
- **Primary key:** account_id (UUIDv7)
- **Important fields:** owner_install_id, name, venue(FOT_VIRTUAL/BROKER_DEMO/READ_ONLY_VIEW), base_currency, starting_balance, balance, equity_cache, margin_used_cache, leverage_profile, cost_preset_id, status, created_at, reset_from_account_id, config_version
- **Relationships:** 1→N VirtualOrder/Position/Trade/Ledger entries; N→1 install.
- **Indexing considerations:** index(owner_install_id, venue, status); unique(owner_install_id, name, venue).
- **Retention:** Permanent for accounts with trades; resets clone/new account.
- **Immutability requirements:** Ledger entries immutable; balances derived or updated only via transactions; no destructive reset of history.
- **Versioning:** config_version; reset creates new account or version with audit.

## VirtualOrder

- **Purpose:** Instruction to open/close/adjust a simulated or broker-demo position and its lifecycle state.
- **Primary key:** order_id (UUIDv7); idempotency_key unique
- **Important fields:** account_id, trade_plan_id, signal_version_id, instrument_id, venue, side, order_type, time_in_force, quantity, limit_price, stop_price, reduce_only, status, filled_quantity, remaining_quantity, avg_fill_price, expires_at_utc, created_at_utc, submitted_at_utc, closed_at_utc, idempotency_key, risk_assessment_id, model_config_hash, parent_order_id, reject_reason, version
- **Relationships:** N→1 account/trade plan/signal; 1→N VirtualExecution; 1→N child orders (SL/TP).
- **Indexing considerations:** Unique(idempotency_key); index(account_id, status); index(instrument_id, created_at_utc); index(trade_plan_id).
- **Retention:** Permanent.
- **Immutability requirements:** Events append-only; status is a projection; price/quantity amendments create versioned events.
- **Versioning:** event sequence + entity version; row-level projection rebuildable from events.

## VirtualExecution

- **Purpose:** An actual simulated/demo fill (or partial fill) with price, quantity, costs, and model provenance.
- **Primary key:** execution_id (UUIDv7)
- **Important fields:** order_id, account_id, venue, fill_seq, quantity, price, bid_at_fill, ask_at_fill, price_source_feed_id, bar_or_tick_ref, fill_model_id, latency_ms, spread_cost, commission, slippage_cost, swap_cost, fees_json, executed_at_utc, known_at_utc, reported_at_utc, ambiguity_flag, external_broker_exec_id(nullable), raw_ref
- **Relationships:** N→1 VirtualOrder; triggers ledger entries/position events; included in VirtualTrade.
- **Indexing considerations:** Unique(order_id, fill_seq); index(account_id, executed_at_utc); partial unique(external_broker_exec_id) where not null.
- **Retention:** Permanent.
- **Immutability requirements:** Strictly immutable; corrections via reversal execution + audit.
- **Versioning:** fill_seq; model/config hash retained.

## VirtualPosition

- **Purpose:** Current net exposure per account/instrument (and optionally strategy/plan) derived from executions.
- **Primary key:** position_id; natural unique(account_id, instrument_id, position_scope_key) when netting
- **Important fields:** account_id, instrument_id, venue, scope_key, net_quantity, avg_entry_price, realized_pnl, unrealized_pnl_cache, fees_paid, current_stop, current_targets[], break_even_applied, trailing_state, opened_at_utc, updated_at_utc, status(open/closed), version
- **Relationships:** N→1 account/instrument; derived from executions; 1→N position events; linked to virtual trades.
- **Indexing considerations:** Unique(account_id, instrument_id, scope_key); index(account_id, status).
- **Retention:** Closed positions retained; cache values rebuildable.
- **Immutability requirements:** Derived state; every change backed by immutable execution/order events.
- **Versioning:** projection version/event offset; rebuildable from ledger.

## VirtualTrade

- **Purpose:** Closed round-trip (or assigned lot/trade unit) with entry/exit legs, costs, P&L, and decision links.
- **Primary key:** trade_id (UUIDv7)
- **Important fields:** account_id, instrument_id, venue, direction, strategy_id/version, signal_version_id, decision_snapshot_id, risk_assessment_id, opened_at_utc, closed_at_utc, entry_avg_price, exit_avg_price, quantity, gross_pnl, costs_json, net_pnl, r_multiple, mae, mfe, exit_reason, ambiguity_flags[], trade_review_id
- **Relationships:** N→1 account; references signal/decision/risk; 1→0..1 TradeReview; composed from position/order events.
- **Indexing considerations:** index(account_id, closed_at_utc); index(strategy_id, closed_at_utc); index(signal_version_id).
- **Retention:** Permanent.
- **Immutability requirements:** Immutable once closed; corrections create adjustment/correction record linked to original.
- **Versioning:** accounting schema version; adjustment_ref.

## TradeReview

- **Purpose:** Structured post-trade review separating decision quality from outcome.
- **Primary key:** review_id (UUIDv7)
- **Important fields:** trade_id, signal_version_id, reviewer_type(user/system), decision_quality_score, component_scores_json, process_checklist_json, outcome_label(win/loss/breakeven), adherence_to_plan, lessons[], evidence_refs[], created_at_utc, updated_at_utc, version
- **Relationships:** 1→1 VirtualTrade; N→1 SignalVersion; links to MemoryRecord/AuditEvent.
- **Indexing considerations:** Unique(trade_id, version); index(created_at_utc).
- **Retention:** Permanent.
- **Immutability requirements:** Append versions; system and user reviews separated.
- **Versioning:** version + author; no overwrite of earlier review.

## AIModel

- **Purpose:** Registry of AI models/versions and their capabilities/pricing metadata.
- **Primary key:** model_key; unique(provider_id, provider_model_id, model_version_or_snapshot)
- **Important fields:** provider_id, provider_model_id, display_name, model_version, modality[], supports_json_schema, supports_tools, supports_vision, context_window, max_output, pricing_ref, data_policy_class, status, discovered_at, metadata_source, last_verified_at
- **Relationships:** N→1 AIProvider; 1→N AIRequest/AgentRun.
- **Indexing considerations:** index(provider_id, status); index(capability tags).
- **Retention:** Permanent metadata history; dynamic pricing kept as versions.
- **Immutability requirements:** Capabilities discovered at time are versioned; don't retroactively change records of past calls.
- **Versioning:** model snapshot/version + metadata_version.

## AIProvider

- **Purpose:** Registry/configuration record for an AI provider and its policy state.
- **Primary key:** provider_id
- **Important fields:** name, adapter_type, base_url_ref, auth_secret_ref(no secret value), data_policy_mode, allowed_tasks[], allowed_models[], status, budget_limit, created_at, updated_at
- **Relationships:** 1→N AIModel/AIRequest; referenced by routing policies.
- **Indexing considerations:** Unique(name); index(status).
- **Retention:** Permanent with policy history.
- **Immutability requirements:** Secret values never stored here; config changes audited and versioned.
- **Versioning:** config_version.

## AIRequest

- **Purpose:** One provider API request/response record with validation, usage, latency, and data-handling metadata.
- **Primary key:** ai_request_id (UUIDv7)
- **Important fields:** provider_id, model_key, task_class, prompt_template_id/version, schema_version, request_hash, redacted_request_ref, response_hash, parsed_output_ref, validation_result, status(success/error/timeout/invalid), error_class, http_status, token_usage, cost_estimate, latency_ms, attempt, fallback_from_request_id, cache_hit, data_policy_mode, created_at_utc, completed_at_utc
- **Relationships:** N→1 provider/model; 1→0..1 AgentRun; referenced by DecisionSnapshot/AuditEvent.
- **Indexing considerations:** index(provider_id, created_at_utc); index(task_class, status); index(request_hash) for dedupe.
- **Retention:** Proposed 90 days for raw payloads / longer for decision-linked metadata; per D13-18.
- **Immutability requirements:** Immutable log record; redacted raw payload stored separately per policy.
- **Versioning:** schema/prompt versions; hash chain optional.

## AgentRun

- **Purpose:** Execution record for one conceptual agent invocation or deterministic replacement within an analysis.
- **Primary key:** agent_run_id (UUIDv7)
- **Important fields:** analysis_id, decision_id(nullable), agent_role, mode(deterministic/statistical/local_model/cloud_vision/validation), input_refs[], output_ref, output_schema_version, status, started_at_utc, completed_at_utc, ai_request_ids[], code_version, evaluator_version, score, error_json, cost_estimate, latency_ms
- **Relationships:** N→1 AnalysisRecord/DecisionSnapshot; 1→N AIRequest; output referenced in hypotheses/evidence.
- **Indexing considerations:** index(analysis_id); index(agent_role, status); index(started_at_utc).
- **Retention:** Tied to decisions/replay; proposed permanent metadata.
- **Immutability requirements:** Completed run immutable; retries are new runs.
- **Versioning:** agent version/code version/evaluator version.

## DecisionSnapshot

- **Purpose:** Immutable complete record of a Final Decision Engine output at a point in time.
- **Primary key:** decision_id (UUIDv7); unique(decision_hash)
- **Important fields:** instrument_id, timeframe, snapshot_id, analysis_id, regime_id, strategy_version_id, hypotheses_json, evidence_refs[], contradictions[], invalidation_conditions, expiry_conditions, decision(ENTER/WAIT/REJECT/NO_DECISION), reason_codes[], confidence_components_json, estimated_win_probability(nullable), probability_calibration_ref, risk_assessment_id, data_quality_state, decision_policy_version, code_version, created_at_utc, known_at_utc, decision_version, decision_hash
- **Relationships:** N→1 snapshot/analysis/strategy version; 1→N SignalVersion/TradePlan; referenced by replay/trades.
- **Indexing considerations:** index(instrument_id, created_at_utc); index(decision, decision_policy_version); unique(decision_hash).
- **Retention:** Permanent.
- **Immutability requirements:** Strictly immutable.
- **Versioning:** decision_version + hash + policy/code/agent versions.

## MemoryRecord

- **Purpose:** Unified index for episodic, semantic, and strategy memories with promotion status and provenance.
- **Primary key:** memory_id (UUIDv7)
- **Important fields:** memory_type(episodic/semantic/strategy), title, summary, structured_payload, source_refs[], provenance_hash, support_count, contradicting_count, confidence_or_effect, uncertainty, status(candidate/validated/retired), valid_from/valid_to, created_at_utc, validated_by, version
- **Relationships:** N→1 source decisions/trades/experiments; links to AuditEvent.
- **Indexing considerations:** index(memory_type, status); full-text index on title/summary; index(valid_from, valid_to).
- **Retention:** Per D13-18; validated memories and audit-linked records retained.
- **Immutability requirements:** Append versions; AI cannot overwrite; retirement is a status event.
- **Versioning:** version + provenance_hash; promotion events audited.

## AuditEvent

- **Purpose:** Tamper-evident append-only log of security, decision, trading, provider, config, and data events.
- **Primary key:** audit_event_id (UUIDv7); sequence per stream
- **Important fields:** occurred_at_utc, recorded_at_utc, actor_type/install_id/user_ref, action, entity_type, entity_id, before_hash, after_hash, details_redacted_json, request_id, ip_or_device_ref(optional), prev_hash, event_hash, schema_version
- **Relationships:** Polymorphic references to all entities; grouped into streams (per install/account/decision).
- **Indexing considerations:** BRIN(occurred_at_utc); index(entity_type, entity_id); unique(event_hash); index(stream_id, sequence).
- **Retention:** Per policy; proposed minimum lifetime of product for critical events.
- **Immutability requirements:** Strictly append-only, hash-chained; no update/delete except approved cryptographic archive procedure.
- **Versioning:** event schema_version; hash chain prev_hash.

## Notification

- **Purpose:** User-facing alert/notification record and delivery state.
- **Primary key:** notification_id (UUIDv7)
- **Important fields:** install_id, channel(in_app/local/push/email...), rule_id, entity_type/entity_id, title, body_redacted, created_at_utc, scheduled_for_utc, sent_at_utc, delivered_at_utc, read_at_utc, status, failure_reason, dedupe_key, deep_link, payload_minimal_json
- **Relationships:** N→1 alert rule (supporting table)/signal/risk; delivery logs.
- **Indexing considerations:** index(install_id, created_at_utc); index(status); unique(dedupe_key, channel).
- **Retention:** Proposed 90 days delivery log; user-visible read history 180 days; per D13-18.
- **Immutability requirements:** Immutable event/attempt; read state is a separate user event.
- **Versioning:** not needed beyond schema; attempts append logs.

## BrokerConnection

- **Purpose:** A permitted broker session bound to an install, with mode, scopes, health, and no live-trading capability.
- **Primary key:** broker_connection_id (UUIDv7)
- **Important fields:** install_id, broker_id, mode(READ_ONLY/DEMO), account_ref_masked, credential_ref(secret-manager key, never secret), scopes[], status, health, last_connected_at_utc, last_sync_at_utc, token_expires_at_utc, rate_limit_state, created_at_utc, revoked_at_utc, config_version
- **Relationships:** N→1 install; 1→N BrokerCapability snapshot; 1→N broker-sourced read models/audit events.
- **Indexing considerations:** index(install_id, broker_id, mode); index(status); unique(install_id, broker_id, mode, account_ref_masked) for active.
- **Retention:** Connection metadata/audit permanent; revoked credential purged from secret manager.
- **Immutability requirements:** Mode/scopes cannot be widened in place; new consent creates new version/connection.
- **Versioning:** config_version + consent event; audit chain.

## BrokerCapability

- **Purpose:** Declared and discovered capability set for a broker adapter/connection at a point in time.
- **Primary key:** capability_id (UUIDv7); unique(broker_id, adapter_version, capability_set_hash)
- **Important fields:** broker_id, adapter_version, declared_capabilities_json, discovered_capabilities_json, differences_json, environment(READ_ONLY/DEMO), read_only_proven, demo_order_supported, verified_at_utc, verification_notes, effective_from, status
- **Relationships:** N→1 broker registry/connection; used by capability gate and UI.
- **Indexing considerations:** index(broker_id, environment, status); unique(capability_set_hash).
- **Retention:** Permanent versions.
- **Immutability requirements:** Immutable snapshot per verification; new discovery creates new record.
- **Versioning:** adapter_version + verification version.
