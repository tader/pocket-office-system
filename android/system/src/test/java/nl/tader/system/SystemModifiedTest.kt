package nl.tader.system
import java.time.*
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class SystemModifiedTest {
 private val zone=ZoneId.of("Europe/Amsterdam")
 private fun ms(y:Int,m:Int,d:Int,h:Int,min:Int)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
 private val now=ms(2026,11,5,14,0)
 @Test fun todayShowsTime(){assertEquals("09:07",SystemModified.label(ms(2026,11,5,9,7),now,zone,Locale("nl")))}
 @Test fun otherDayShowsDayAndMonth(){assertEquals("4 nov",SystemModified.label(ms(2026,11,4,23,59),now,zone,Locale("nl")).removeSuffix("."));assertEquals("3 Feb",SystemModified.label(ms(2025,2,3,8,0),now,zone,Locale.ENGLISH))}
 @Test fun unknownShowsDash(){assertEquals("—",SystemModified.label(null,now,zone,Locale("nl")));assertEquals("—",SystemModified.label(0,now,zone,Locale("nl")))}
}
