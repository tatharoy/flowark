import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../api/client';
import type { PromptDto } from './prompts';

export const promptsKey = (productId: number) => ['product', productId, 'prompts'];
export const usePrompts = (productId: number) => useQuery({ queryKey: promptsKey(productId), queryFn: () => api.get<PromptDto[]>(`/products/${productId}/prompts`) });

export type PromptChange = Pick<PromptDto, 'name' | 'text' | 'favorite' | 'query'> & { id?: number; version?: number };
export function useSavePrompt(productId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, version, name, text, favorite, query }: PromptChange) => {
      const body = { version, name, text, favorite, query };
      return id ? api.put<PromptDto>(`/products/${productId}/prompts/${id}`, body) : api.post<PromptDto>(`/products/${productId}/prompts`, body);
    },
    onSettled: () => client.invalidateQueries({ queryKey: promptsKey(productId) }),
  });
}
