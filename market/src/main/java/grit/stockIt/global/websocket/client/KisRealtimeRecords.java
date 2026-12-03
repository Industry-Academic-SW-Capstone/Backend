package grit.stockIt.global.websocket.client;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// KIS 실시간 프레임(0|TR_ID|건수|데이터)의 데이터를 레코드로 나눈다. 틱이 몰리면 여러 건이 구분자 없이 ^ 로 이어 붙어 온다.
// 레코드당 필드 수는 TR 버전마다 달라(H0STCNT0 46·47개) 고정하지 않고 전체 필드 수를 건수로 나눠 구한다.
@Slf4j
final class KisRealtimeRecords {

    private KisRealtimeRecords() {
    }

    static List<String[]> split(String countField, String data) {
        String[] fields = data.split("\\^", -1);
        int count = parseCount(countField);
        if (count <= 1) {
            return List.<String[]>of(fields);
        }
        if (fields.length % count != 0) {
            log.warn("KIS 실시간 데이터 필드 수({})가 건수({})로 나누어떨어지지 않아 첫 레코드로만 읽습니다.", fields.length, count);
            return List.<String[]>of(fields);
        }
        int width = fields.length / count;
        List<String[]> records = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            records.add(Arrays.copyOfRange(fields, i * width, (i + 1) * width));
        }
        return records;
    }

    private static int parseCount(String countField) {
        try {
            return Integer.parseInt(countField.trim());
        } catch (NumberFormatException e) {
            log.warn("KIS 실시간 데이터 건수를 읽지 못해 1건으로 읽습니다: {}", countField);
            return 1;
        }
    }
}
