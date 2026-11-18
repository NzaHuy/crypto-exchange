package com.cryptoexchange.trading.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TradingPairRepositoryTest {

    @Test
    @DisplayName("TradingPairRepository interface contract declares findByStatusOrderBySymbolAsc")
    void shouldDeclareFindByStatusOrderBySymbolAscMethod() throws NoSuchMethodException {
        var method =
                TradingPairRepository.class.getMethod(
                        "findByStatusOrderBySymbolAsc", TradingPairStatus.class);
        assertThat(method).isNotNull();
        assertThat(method.getReturnType()).isEqualTo(List.class);
    }

    @Test
    @DisplayName("TradingPairRepository mock verifies status query invocation")
    void shouldQueryByStatusOrderBySymbolAsc() {
        TradingPairRepository repository = mock(TradingPairRepository.class);
        TradingPair pair = mock(TradingPair.class);
        when(repository.findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING))
                .thenReturn(List.of(pair));

        List<TradingPair> activePairs =
                repository.findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING);

        assertThat(activePairs).containsExactly(pair);
        verify(repository).findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING);
    }

    @Test
    @DisplayName("TradingPairRepository interface contract declares findBySymbol")
    void shouldDeclareFindBySymbolMethod() throws NoSuchMethodException {
        var method = TradingPairRepository.class.getMethod("findBySymbol", String.class);
        assertThat(method).isNotNull();
        assertThat(method.getReturnType()).isEqualTo(Optional.class);
    }

    @Test
    @DisplayName("TradingPairRepository mock verifies findBySymbol invocation")
    void shouldQueryBySymbol() {
        TradingPairRepository repository = mock(TradingPairRepository.class);
        TradingPair pair = mock(TradingPair.class);
        when(repository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(pair));

        var result = repository.findBySymbol("BTC_USDT");

        assertThat(result).contains(pair);
        verify(repository).findBySymbol("BTC_USDT");
    }
}
