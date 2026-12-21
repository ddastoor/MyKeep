// Dedicated lazy-loaded screen for Spending & receipt totals (Insights).
import { useMemo, useState } from 'react'
import * as store from '../store'
import { formatMoney, SPENDING_PERIODS, summarizeSpending, type SpendingPeriod } from '../domain/knowledgeTools'
import { openNote } from './common'
import { Icon } from './Icon'

export function SpendingScreen() {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [period, setPeriod] = useState<SpendingPeriod>('all')
  const [tagId, setTagId] = useState<string | null>(null)

  const allTime = useMemo(() => summarizeSpending(notes, s.tags, 'all', null), [notes, s.tags])
  const summary = useMemo(() => summarizeSpending(notes, s.tags, period, tagId), [notes, s.tags, period, tagId])

  const filterTags = useMemo(() => {
    const ids = new Set(allTime.entries.flatMap((e) => e.tagIds))
    return s.tags.filter((t) => ids.has(t.id)).sort((a, b) => a.name.localeCompare(b.name))
  }, [allTime, s.tags])

  return (
    <div data-testid="spending-screen" style={{ maxWidth: 920 }}>
      <h1 className="page-title">Spending &amp; receipts</h1>
      <p className="page-sub" data-testid="spending-subtitle">
        {summary.entries.length === 0
          ? 'Currency amounts from your notes and scanned receipts appear here automatically. Locked and trashed notes stay private.'
          : `${summary.entries.length} item${summary.entries.length === 1 ? '' : 's'} across ${summary.noteCount} note${summary.noteCount === 1 ? '' : 's'}. Locked and trashed notes are excluded.`}
      </p>

      <div className="chips" role="group" aria-label="Time period" data-testid="spending-periods">
        {SPENDING_PERIODS.map((p) => (
          <button
            key={p.id}
            type="button"
            className={`chip${period === p.id ? ' selected' : ''}`}
            aria-pressed={period === p.id}
            data-testid={`spending-period-${p.id}`}
            onClick={() => setPeriod(p.id)}
          >
            {p.label}
          </button>
        ))}
      </div>

      {filterTags.length > 0 && (
        <div className="chips" role="group" aria-label="Filter by tag" data-testid="spending-tags" style={{ marginTop: 8 }}>
          <button
            type="button"
            className={`chip${tagId == null ? ' selected' : ''}`}
            aria-pressed={tagId == null}
            data-testid="spending-tag-all"
            onClick={() => setTagId(null)}
          >
            All tags
          </button>
          {filterTags.map((t) => (
            <button
              key={t.id}
              type="button"
              className={`chip${tagId === t.id ? ' selected' : ''}`}
              aria-pressed={tagId === t.id}
              data-testid={`spending-tag-${t.id}`}
              onClick={() => setTagId((cur) => (cur === t.id ? null : t.id))}
            >
              {t.name}
            </button>
          ))}
        </div>
      )}

      {summary.entries.length === 0 ? (
        <div className="panel" data-testid="spending-empty" style={{ marginTop: 14 }}>
          <div className="row" style={{ gap: 10 }}>
            <Icon name="receipt" size={24} />
            <strong>{period === 'all' && tagId == null ? 'No amounts found yet' : 'No amounts match this filter'}</strong>
          </div>
          <p className="muted small" style={{ marginTop: 8, marginBottom: 0 }}>
            Write amounts in any note or scanned receipt — like ₹1,250 Groceries, $49.99 Hosting, or 450 AED Hotel — and totals will roll up here automatically.
          </p>
        </div>
      ) : (
        <>
          <div className="stat-tiles wide" data-testid="spending-totals" style={{ marginTop: 14 }}>
            {summary.byCurrency.map((ct) => (
              <div key={ct.currency}>
                <b>{ct.formatted}</b>
                <span>{ct.count} item{ct.count === 1 ? '' : 's'}</span>
              </div>
            ))}
          </div>

          <div className="spending-breakdowns">
            {summary.byMonth.length > 0 && (
              <section className="panel" data-testid="spending-by-month">
                <h2 className="section-label" style={{ marginTop: 0 }}>By month</h2>
                <div className="spending-list">
                  {summary.byMonth.map((m) => (
                    <div key={m.monthKey} className="spending-row">
                      <div className="spending-row-main">
                        <strong>{m.monthLabel}</strong>
                        <span className="muted small">{m.entryCount} item{m.entryCount === 1 ? '' : 's'}</span>
                      </div>
                      <span className="spending-amount">{m.totals.map((t) => t.formatted).join(' · ')}</span>
                    </div>
                  ))}
                </div>
              </section>
            )}

            {summary.byTag.length > 0 && (
              <section className="panel" data-testid="spending-by-tag">
                <h2 className="section-label" style={{ marginTop: 0 }}>By tag</h2>
                <div className="spending-list">
                  {summary.byTag.map((t) => (
                    <div
                      key={t.tagId ?? 'untagged'}
                      className={`spending-row${t.tagId ? ' clickable' : ''}`}
                      onClick={t.tagId ? () => setTagId((cur) => (cur === t.tagId ? null : t.tagId)) : undefined}
                    >
                      <div className="spending-row-main">
                        <strong>{t.tagName}</strong>
                        <span className="muted small">{t.entryCount} item{t.entryCount === 1 ? '' : 's'}</span>
                      </div>
                      <span className="spending-amount">{t.totals.map((x) => x.formatted).join(' · ')}</span>
                    </div>
                  ))}
                </div>
              </section>
            )}
          </div>

          <section className="panel" data-testid="spending-entries" style={{ marginTop: 14 }}>
            <h2 className="section-label" style={{ marginTop: 0 }}>Recent items</h2>
            <div className="spending-list">
              {summary.entries.map((entry, idx) => (
                <button
                  key={`${entry.noteId}_${idx}_${entry.amount}`}
                  type="button"
                  className="spending-entry-btn"
                  data-testid={`spending-entry-${idx}`}
                  onClick={() => openNote(entry.noteId)}
                >
                  <div className="spending-row-main">
                    <span className="spending-entry-label">{entry.label}</span>
                    <span className="muted small">{entry.noteTitle} · {entry.monthLabel}</span>
                  </div>
                  <span className="spending-amount">{formatMoney(entry.currency, entry.amount)}</span>
                </button>
              ))}
            </div>
          </section>
        </>
      )}
    </div>
  )
}
