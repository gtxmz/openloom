package com.openloom.core.excel;

import java.util.List;

public interface ExcelDataSave<T> {
    void saveData(List<T> data);
}
