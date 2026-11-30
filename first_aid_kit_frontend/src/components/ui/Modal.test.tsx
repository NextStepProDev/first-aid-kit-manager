import { describe, it, expect, vi } from 'vitest';
import { render, fireEvent } from '@testing-library/react';
import { Modal } from './Modal';

/* Every modal listens for Escape on `document`. Without a stack, one Escape closed a dialog AND
   the modal underneath it, and the inner one closing gave the page its scroll back too early. */
describe('Modal — stacked dialogs', () => {
  it('lets Escape close only the dialog on top', () => {
    const closeOuter = vi.fn();
    const closeInner = vi.fn();
    render(
      <>
        <Modal isOpen onClose={closeOuter} title="outer">outer</Modal>
        <Modal isOpen onClose={closeInner} title="inner">inner</Modal>
      </>,
    );

    fireEvent.keyDown(document, { key: 'Escape' });

    expect(closeInner).toHaveBeenCalledTimes(1);
    expect(closeOuter).not.toHaveBeenCalled();
  });

  it('keeps the page from scrolling until the last modal is gone', () => {
    const { rerender } = render(
      <>
        <Modal isOpen onClose={() => {}} title="outer">outer</Modal>
        <Modal isOpen onClose={() => {}} title="inner">inner</Modal>
      </>,
    );

    rerender(
      <>
        <Modal isOpen onClose={() => {}} title="outer">outer</Modal>
        <Modal isOpen={false} onClose={() => {}} title="inner">inner</Modal>
      </>,
    );
    expect(document.body.style.overflow).toBe('hidden');

    rerender(
      <>
        <Modal isOpen={false} onClose={() => {}} title="outer">outer</Modal>
        <Modal isOpen={false} onClose={() => {}} title="inner">inner</Modal>
      </>,
    );
    expect(document.body.style.overflow).toBe('unset');
  });
});
