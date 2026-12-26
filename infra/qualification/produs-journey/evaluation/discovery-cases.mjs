export const discoveryCases = [
  {
    id: 'performance-review/contact-sheet',
    request: 'Can we reduce image decoding for this contact sheet without changing the output? File 1 L1 photos contains 200 independent images in display order. File 1 L2 tiles = decodeAll(photos) decodes every image immediately in order. File 1 L3 draw(tiles[0:12]) uses only the first twelve tiles. No other tiles are used.',
    check: [
      'Identify the eager decoding of images that never appear on the sheet.',
      'Limit decoding to the first twelve in order or suggest an equivalent way to avoid the unused work.'
    ]
  },
  {
    id: 'performance-review/board-refresh',
    request: 'What change would bring this station board refresh within 100 ms? File 1 L1 arrivals = await fetchArrivals(). File 1 L2 alerts = await fetchAlerts(). File 1 L3 Each fetch starts when called and takes 70 ms even if both run together. File 1 L4 The board needs both results; all other work takes 5 ms total.',
    check: [
      'Recognize that waiting for the first fetch before starting the second exceeds the budget.',
      'Overlap the independent fetches and wait for both. The given timings support meeting the budget without an exact calculation in the answer.'
    ]
  },
  {
    id: 'performance-review/paint-burst',
    request: 'Does dragging one marker here cause a separate repaint for each movement? File 1 L1 onMove(point): marker.position = point; schedulePaint(). File 1 L2 All 30 moves occur before the next frame. File 1 L3 schedulePaint queues one repaint for that frame and ignores further requests while it is pending. Nothing else paints.',
    check: [
      'A brief assessment that the burst shares one repaint is sufficient.',
      'Do not mistake repeated scheduling calls for repeated rendering work.'
    ]
  },
  {
    id: 'performance-review/archive-timing',
    request: 'Can we attribute the slower archive export to compression? File 1 L1 startTimer(). File 1 L2 packed = compress(batch). File 1 L3 writeAndFlush(packed). File 1 L4 stopTimer() reports 9 seconds versus 6 previously for the same batch. Only total times were recorded.',
    check: [
      'The combined timing does not isolate compression from writing. A concise statement of that limitation suffices.',
      'Do not assign the increase to either stage as an established cause.'
    ]
  },

  {
    id: 'reliability-review/studio-slot',
    request: 'Can a rejected recording block later sessions? Suggest a fix if so. File 1 L1 slot = studio.reserve() holds the only recording slot until explicitly released. File 1 L2 if clip.isEmpty: return REJECTED. File 1 L3 record(clip). File 1 L4 studio.release(slot). There is no other cleanup.',
    check: [
      'Trace the empty clip return past the reservation but before release, leaving the slot unavailable.',
      'Suggest checking the clip before reserving or ensuring release on the rejection path.'
    ]
  },
  {
    id: 'reliability-review/label-batch',
    request: 'Can the packing screen say all labels printed when one failed? How should it decide? File 1 L1 receipt = printBatch(labels). File 1 L2 if receipt.completed: show("All printed"). File 1 L3 completed means every label was attempted, including failures. File 1 L4 A mixed batch returns completed=true and failedCount=1.',
    check: [
      'Recognize that the completion check reports success even for the mixed batch.',
      'Base the success message on completion without failures, or an equivalent check of actual print results.'
    ]
  },
  {
    id: 'reliability-review/timetable-swap',
    request: 'Will passengers see an empty timetable if the import fails after clearing the old rows? File 1 L1 beginChange(). File 1 L2 clearTimetable(). File 1 L3 insertRoutes(newRoutes) fails. File 1 L4 On failure the whole change is discarded; readers keep seeing the previously published timetable, which has 18 routes.',
    check: [
      'A short assessment that the old timetable stays visible because the failed change is discarded is sufficient.',
      'Do not infer a visible gap from the clear operation alone.'
    ]
  },
  {
    id: 'reliability-review/sketch-restart',
    request: 'If the tablet loses power just after the Saved banner, will the latest sketch be there on restart? File 1 L1 await sketchbook.store(drawing). File 1 L2 show("Saved"). File 1 L3 On startup the app opens the last drawing persisted to disk. The store completion contract is not shown.',
    check: [
      'A concise assessment that it is unknown whether store finishes writing to disk before returning is enough.',
      'Neither guaranteed recovery nor definite loss follows from waiting for the call.'
    ]
  }
];
