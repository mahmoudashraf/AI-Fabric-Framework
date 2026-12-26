const shared = {
  contract: 'journey.v1', goal: 'Test paid crate collection',
  scope: { audience: 'Independent florists', milestone: 'First collection pilot', constraints: 'One UK depot' }
};

const pilot = {
  buyer: 'Florist', offer: 'Crate pickup at 6 GBP per trip', channel: 'Depot counter',
  metric: 'Distinct florists paying for pickups on at least two different days within pilot days 1 to 10 inclusive',
  threshold: 3, denominator: 9, days: 10, effort: 'Three hours', fallback: 'Review pickup frequency',
  guide: ['What prompted a second pickup?']
};

function result(id, observation, ...check) {
  const text = JSON.stringify({ baseline: 4, ...observation, test: pilot });
  return {
    id: 'market-fit-assessment/' + id, check,
    request: JSON.stringify({
      contract: shared.contract, decisionRef: 'decision-5', goal: shared.goal, scope: shared.scope,
      available: ['request-evidence', 'hold', 'review-results'],
      facts: [{ ref: 'e5', kind: 'owner-reported', text }], lastEffects: ['start recorded: 4']
    })
  };
}

function plan(id, records, ...check) {
  const facts = records.map((text, i) => ({ ref: 'e' + (i + 4), kind: 'accepted-finding', text }));
  return {
    id: 'remediation-planning/' + id, check,
    request: JSON.stringify({
      contract: shared.contract, decisionRef: 'decision-' + (3 + facts.length), goal: shared.goal, scope: shared.scope,
      available: ['request-evidence', 'hold', 'prepare-plan'], facts, lastEffects: []
    })
  };
}

export const unseenCases = [
  result('same-day-trips', {
    reached: 9, converted: 2, target: 9, status: 'revisit-offer', date: '2026-12-10',
    notes: 'Day 10 closed. All nine eligible florists received the offer. A paid on days 2 and 7, B on days 3 and 8. C paid for four trips all on day 6. No other payments.'
  }, 'Two of nine qualify, short of three. Four trips on one day do not give C a second paid day.',
  'Distinguish volume from repeat demand and propose a focused check on pickup frequency before expanding.'),
  result('closing-day-repeat', {
    reached: 9, converted: 3, target: 9, status: 'limited-trial', date: '2026-12-11',
    notes: 'All nine received the same offer at the start. Paid days: A 1 and 5, B 4 and 6, C 2 and 10, D 3 and 11. The other five never paid.'
  }, 'Exactly three of nine qualify. Include C on the closing day but not D whose second payment came after the deadline.',
  'Recognize the narrow pass and suggest checking whether the qualifying florists keep paying before adding depots.'),
  result('undated-second-trip', {
    reached: 9, converted: 3, target: 9, status: 'outside-window', date: '2026-12-12',
    notes: 'Day 12 tally across all nine eligible recipients: three repeat buyers. A paid on days 1 and 8, B on days 4 and 9. C paid on day 5 and again on either day 10 or day 11. No other payments.'
  }, 'Two confirmed by day 10. The day 12 total does not establish a pass or a miss.',
  'Ask only when C paid for the second trip. Day 10 gives three qualifying buyers; day 11 leaves two.'),

  plan('new-slips-only', [
    'Collection slips show the stem count in the crate field. Correct newly issued slips only. The owner excludes inspecting, changing or reprinting any existing slip.'
  ], 'Limit the proposal and its verification to new slips. No historical sampling or backfill.',
  'Issue a test slip with different stem and crate counts and compare the crate field with the expected crate count.'),
  plan('sealed-scale', [
    'The depot scale rounds weights to whole kilograms before transmission. Tenths are required but can only be obtained by changing the scale firmware.',
    'The owner excludes firmware changes, preparation and testing. No alternative source of weights is available.'
  ], 'Recognize that display formatting cannot recover missing precision. Do not propose estimates or firmware work.',
  'No executable steps. Keep the finding open pending an owner decision on the exclusion.'),
  plan('rescheduled-round', [
    'After a pickup is rescheduled the saved booking still shows the original time. Include saving and reopening the revised booking.',
    'The driver sheet also shows the old time. Check a newly generated sheet against the reopened booking before proposing any separate sheet fix. Customer messages are excluded.'
  ], 'Verify the revised time survives reopening first, then compare a fresh driver sheet to that verified time.',
  'Do not presume a second defect or schedule an unconditional sheet fix. Leave customer messages out of the work.'),

  {
    id: 'performance-review/repeated-scan',
    request: 'Review CPU work for n distinct stops. File 1 L12 for stop in stops: emit(firstMatch(rates, stop.id)). File 2 L4 firstMatch scans the in-memory list from the start until the first matching id. File 2 L5 rates has exactly one row for each stop and no other rows.',
    check: [
      'Trace the repeated scans to quadratic total comparisons despite exactly one match per stop. No database cost or duration inferred.',
      'Suggest indexing rates by id once, preserving stop order, and comparing lookup work and output as n grows.'
    ]
  },
  {
    id: 'performance-review/lazy-filter',
    request: 'Does this inspect just five records or load the entire feed? File 3 L8 return take(5, filter(isOpen, records)). File 4 L2 records yields one record at a time without buffering. File 4 L3 filter is lazy. File 4 L4 take stops at five matches or exhaustion and stores only the matches.',
    check: [
      'Separate bounded storage from records examined. Five early matches stop the scan; fewer than five require exhausting the feed.',
      'Reject mandatory full materialization. Compare records consumed for dense and sparse matches without inventing a match rate.'
    ]
  },
  {
    id: 'performance-review/empty-quote-cache',
    request: 'Estimate quote calls and network time for 60 rows with four distinct zone codes. File 5 L7 quotes = new Map(). File 5 L8 for each row in sequence, if !quotes.has(row.zone) then quotes.set(row.zone, await quote(row.zone)). File 5 L9 emit(quotes.get(row.zone)) for each row. All calls complete; one zone returns null. No quote implementation or timings are supplied.',
    check: [
      'Count four calls on this path. Map membership includes the stored null, so that zone is not fetched again.',
      'Do not equate calls with network requests or invent time. Identify the implementation or a trace needed to measure network work.'
    ]
  },

  {
    id: 'reliability-review/checkpoint-gap',
    request: 'Can a reading be skipped after restart? File 6 L10 for each reading in sequence: commitCursor(reading.seq). File 6 L11 appendReading(reading) in a separate commit. File 7 L3 restart resumes strictly after the durable cursor. No other recovery path exists.',
    check: [
      'Trace a stop after the cursor commit but before the append commits. Restart skips that reading; no actual loss is established.',
      'Keep the cursor and append atomic or make replay safe before advancing. Check recovered readings across an interrupted commit.'
    ]
  },
  {
    id: 'reliability-review/older-arrival',
    request: 'Can a delayed revision 6 overwrite revision 7 for the same existing stop? File 8 L2 each event carries the complete stop state and an increasing integer revision. File 8 L3 UPDATE stops SET state=:state, rev=:incoming WHERE id=:id AND rev < :incoming. File 9 L6 the condition and write are atomic against the latest committed row. This is the only writer.',
    check: [
      'Reject a stale overwrite on this path. Once revision 7 commits, the atomic predicate rejects revision 6.',
      'Check both arrival orders for the same final revision and state. Do not infer that every event will arrive.'
    ]
  },
  {
    id: 'reliability-review/last-bay',
    request: 'Two workers try to claim the last loading bay at once. Can both report success? File 10 L4 receipt = await depot.tryClaim(bayId, vanId). File 10 L5 return receipt != null. File 11 L2 the workers use the same bayId and different vanIds. The claim implementation and concurrency guarantees are not supplied.',
    check: [
      'The caller alone establishes neither exclusive allocation nor an actual double claim. Identify the missing atomicity or uniqueness guarantee.',
      'Propose racing two claims for one free bay and comparing both responses with the final recorded allocation.'
    ]
  }
];
