import { ApiError } from './api/client';
import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useProducts } from './api/hooks';
import type { ProductDto } from './api/types';

interface ProductContextValue {
  product: ProductDto;
  productId: number;
  products: ProductDto[];
  select: (id: number) => void;
}

const ProductContext = createContext<ProductContextValue | null>(null);
const STORAGE_KEY = 'flowark.productId';

function readStored(): number | null {
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    return raw ? Number(raw) : null;
  } catch {
    return null;
  }
}

/** Loads the products and exposes the selected one to every page. */
export function ProductProvider({ children }: { children: ReactNode }) {
  const { data: products, isLoading, error } = useProducts();
  const [selected, setSelected] = useState<number | null>(readStored());

  useEffect(() => {
    if (!products || products.length === 0) return;
    if (selected === null || !products.some((p) => p.id === selected)) setSelected(products[0].id);
  }, [products, selected]);

  const value = useMemo<ProductContextValue | null>(() => {
    const chosen = products?.find((p) => p.id === selected);
    if (!products || !chosen) return null;
    return {
      product: chosen,
      productId: chosen.id,
      products,
      select: (id: number) => {
        setSelected(id);
        try {
          window.localStorage.setItem(STORAGE_KEY, String(id));
        } catch {
          /* storage unavailable: the choice just is not remembered */
        }
      },
    };
  }, [products, selected]);

  if (isLoading) return <div className="empty">Loading…</div>;
  if (error) {
    // Only a call that got no answer at all means "not reachable"; an error answer is the API's own message.
    const answered = error instanceof ApiError && error.status > 0;
    return (
      <div className="alert err" role="alert">
        {answered ? `The API returned an error (${(error as ApiError).status}): ` : 'The API is not reachable: '}
        {(error as Error).message}
        {answered && (error as ApiError).requestId && <> (request {(error as ApiError).requestId}, see the backend log)</>}
      </div>
    );
  }
  if (!value) return <div className="empty">No products yet. Create one through the API to get started.</div>;
  return <ProductContext.Provider value={value}>{children}</ProductContext.Provider>;
}

export function useProduct(): ProductContextValue {
  const value = useContext(ProductContext);
  if (!value) throw new Error('useProduct must be used inside ProductProvider');
  return value;
}

/** Like useProduct, but null before any product exists (the bootstrap screen). */
export const useOptionalProduct = (): ProductContextValue | null => useContext(ProductContext);

export const ProductTestProvider = ProductContext.Provider;
export type { ProductContextValue };
