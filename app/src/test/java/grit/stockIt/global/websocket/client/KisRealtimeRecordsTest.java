package grit.stockIt.global.websocket.client;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("KisRealtimeRecords")
class KisRealtimeRecordsTest {

    @Test
    @DisplayName("건수가 1이면 데이터 전체가 한 레코드다")
    void split_single() {
        List<String[]> records = KisRealtimeRecords.split("001", record("005930", "71200", 46));

        assertThat(records).hasSize(1);
        assertThat(records.get(0)).hasSize(46);
    }

    @Test
    @DisplayName("여러 건이 이어 붙어 오면 건수만큼 나눈다 — 공식 예제 0|H0STCNT0|004|…")
    void split_batched() {
        String data = String.join("^",
                record("005930", "71200", 46), record("005930", "71300", 46), record("000660", "120000", 46));

        List<String[]> records = KisRealtimeRecords.split("003", data);

        assertThat(records).hasSize(3);
        assertThat(records).allSatisfy(r -> assertThat(r).hasSize(46));
        assertThat(records).extracting(r -> r[0] + ":" + r[2])
                .containsExactly("005930:71200", "005930:71300", "000660:120000");
    }

    @Test
    @DisplayName("레코드당 필드 수를 고정하지 않는다 — 47개짜리 버전도 나뉜다")
    void split_batched_47fields() {
        List<String[]> records = KisRealtimeRecords.split("002",
                record("005930", "71200", 47) + "^" + record("005930", "71300", 47));

        assertThat(records).extracting(r -> r[2]).containsExactly("71200", "71300");
        assertThat(records).allSatisfy(r -> assertThat(r).hasSize(47));
    }

    @Test
    @DisplayName("빈 필드도 개수에 넣는다 — 끝의 빈 값이 빠지면 레코드 폭이 틀어진다")
    void split_keepsTrailingEmptyFields() {
        String withEmptyTail = record("005930", "71200", 45) + "^";

        List<String[]> records = KisRealtimeRecords.split("002", withEmptyTail + "^" + withEmptyTail);

        assertThat(records).hasSize(2);
        assertThat(records).allSatisfy(r -> assertThat(r).hasSize(46));
    }

    @Test
    @DisplayName("필드 수가 건수로 나누어떨어지지 않으면 예전처럼 첫 레코드로만 읽는다")
    void split_notDivisible_fallsBackToSingle() {
        List<String[]> records = KisRealtimeRecords.split("002", record("005930", "71200", 46) + "^extra");

        assertThat(records).hasSize(1);
        assertThat(records.get(0)[2]).isEqualTo("71200");
    }

    @Test
    @DisplayName("건수를 읽지 못하면 한 레코드로 읽는다")
    void split_badCount() {
        assertThat(KisRealtimeRecords.split("abc", record("005930", "71200", 46))).hasSize(1);
    }

    private static String record(String code, String price, int width) {
        return IntStream.range(0, width)
                .mapToObj(i -> switch (i) {
                    case 0 -> code;
                    case 2 -> price;
                    default -> "f" + i;
                })
                .collect(Collectors.joining("^"));
    }
}
