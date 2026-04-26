package cc.mcstory.lmcore.api;

import java.util.List;

public interface PaginationService {
    int totalPages(int totalItems, int pageSize);

    int clampPage(int page, int totalPages);

    <T> PageResult<T> page(List<T> items, int page, int pageSize);
}
