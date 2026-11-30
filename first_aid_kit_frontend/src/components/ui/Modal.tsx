import React, { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { cn } from '../../utils/cn';
import { X } from 'lucide-react';

interface ModalProps {
  isOpen: boolean;
  onClose: () => void;
  title?: string;
  children: React.ReactNode;
  size?: 'sm' | 'md' | 'lg';
}

const sizeStyles = {
  sm: 'max-w-sm',
  md: 'max-w-md',
  lg: 'max-w-lg',
};

/**
 * Open modals, innermost last. Every modal listens for Escape on `document`, so without it one
 * Escape closed a dialog AND the modal underneath it; and the inner one closing gave the page its
 * scroll back while the outer one still covered it. The same stack as Fire Academy's Modal.
 */
const modalStack: symbol[] = [];

export function Modal({ isOpen, onClose, title, children, size = 'md' }: ModalProps) {
  const [modalId] = useState(() => Symbol('modal'));
  const onCloseRef = useRef(onClose);
  useEffect(() => {
    onCloseRef.current = onClose;
  }, [onClose]);

  useEffect(() => {
    if (!isOpen) return;

    modalStack.push(modalId);
    document.body.style.overflow = 'hidden';

    const handleEscape = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return;
      // Escape belongs to the dialog on top.
      if (modalStack[modalStack.length - 1] !== modalId) return;
      onCloseRef.current();
    };
    document.addEventListener('keydown', handleEscape);

    return () => {
      document.removeEventListener('keydown', handleEscape);
      const index = modalStack.indexOf(modalId);
      if (index !== -1) modalStack.splice(index, 1);
      // The page scrolls again only once the last modal is gone.
      if (modalStack.length === 0) {
        document.body.style.overflow = 'unset';
      }
    };
  }, [isOpen, modalId]);

  if (!isOpen) return null;

  return createPortal(
    <div className="fixed inset-0 z-50 flex items-center justify-center">
      {/* Backdrop */}
      <div
        className="absolute inset-0 bg-black/60 backdrop-blur-sm"
        onClick={onClose}
      />

      {/* Modal */}
      <div
        className={cn(
          'relative w-full mx-4 bg-dark-800 border border-dark-600 rounded-xl shadow-xl',
          sizeStyles[size]
        )}
      >
        {/* Header */}
        {title && (
          <div className="flex items-center justify-between px-6 py-4 border-b border-dark-600">
            <h2 className="text-lg font-semibold text-gray-100">{title}</h2>
            <button
              onClick={onClose}
              className="p-1 rounded-lg text-gray-400 hover:text-gray-200 hover:bg-dark-700 transition-colors"
            >
              <X className="w-5 h-5" />
            </button>
          </div>
        )}

        {/* Content */}
        <div className="p-6">{children}</div>
      </div>
    </div>,
    document.body
  );
}
