package com.aaron.nasmoviestv.ui.livetv

import com.aaron.nasmoviestv.core.livetv.GuideTime
import java.time.Instant

/** Map a logical selected time to the currently rendered cell after listings change. */
internal fun coveringGuideCellStart(cells: List<GuideTime.Cell>, time: Instant): Instant? {
    if (cells.isEmpty()) return null
    val anchor = time.coerceIn(cells.first().start, cells.last().end.minusNanos(1))
    return cells.firstOrNull { !anchor.isBefore(it.start) && anchor.isBefore(it.end) }?.start
}
