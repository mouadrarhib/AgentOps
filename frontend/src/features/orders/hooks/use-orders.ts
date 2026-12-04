import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { ordersApi } from '../api/orders-api'

export function useOrders(page: number) {
  return useQuery({ queryKey: ['orders', page, 10], queryFn: () => ordersApi.list(page, 10) })
}

export function useOrder(id: number, enabled = true) {
  return useQuery({ queryKey: ['order', id], queryFn: () => ordersApi.get(id), enabled: enabled && Number.isInteger(id) && id > 0 })
}

export function useOrderOptions() {
  return useInfiniteQuery({
    queryKey: ['orders', 'ticket-options'],
    initialPageParam: 0,
    queryFn: ({ pageParam }) => ordersApi.list(pageParam, 20),
    getNextPageParam: last => last.page + 1 < last.totalPages ? last.page + 1 : undefined,
  })
}
