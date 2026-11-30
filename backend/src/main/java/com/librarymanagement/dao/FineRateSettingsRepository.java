package com.librarymanagement.dao;

import java.math.BigDecimal;
import java.sql.SQLException;

public interface FineRateSettingsRepository {
    BigDecimal fineRate() throws SQLException;

    void setFineRate(long adminId, BigDecimal rate) throws SQLException;
}
