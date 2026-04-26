package cc.mcstory.lmcore.internal.pagination;

import cc.mcstory.lmcore.api.PageResult;
import cc.mcstory.lmcore.api.PaginationService;

import java.util.ArrayList;
import java.util.List;

public final class DefaultPaginationService implements PaginationService {
    @Override
    public int totalPages(int totalItems, int pageSize) {
        int safePageSize = Math.max(1, pageSize);
        return Math.max(1, (totalItems + safePageSize - 1) / safePageSize);
    }

    @Override
    public int clampPage(int page, int totalPages) {
        return Math.max(1, Math.min(Math.max(1, totalPages), page));
    }

    @Override
    public <T> PageResult<T> page(List<T> items, int page, int pageSize) {
        List<T> safeItems = items == null ? new ArrayList<T>() : items;
        int safePageSize = Math.max(1, pageSize);
        int totalPages = totalPages(safeItems.size(), safePageSize);
        int currentPage = clampPage(page, totalPages);
        int from = Math.min((currentPage - 1) * safePageSize, safeItems.size());
        int to = Math.min(from + safePageSize, safeItems.size());
        return new PageResult<T>(new ArrayList<T>(safeItems.subList(from, to)), currentPage, safePageSize, safeItems.size(), totalPages);
    }
}
