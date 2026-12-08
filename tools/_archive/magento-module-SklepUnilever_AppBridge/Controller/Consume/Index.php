<?php
declare(strict_types=1);

namespace SklepUnilever\AppBridge\Controller\Consume;

use Magento\Customer\Model\Session as CustomerSession;
use Magento\Framework\App\Action\HttpGetActionInterface;
use Magento\Framework\App\RequestInterface;
use Magento\Framework\Controller\Result\RedirectFactory;
use Magento\Framework\Message\ManagerInterface;
use SklepUnilever\AppBridge\Model\TokenService;

/**
 * PC otwiera ten URL w zwykłej przeglądarce.
 * Magento ustawia własne cookies sesji (HttpOnly) — bez rozszerzenia.
 *
 * GET /sklepunilever-bridge/consume?t=...
 */
class Index implements HttpGetActionInterface
{
    public function __construct(
        private readonly RequestInterface $request,
        private readonly TokenService $tokenService,
        private readonly CustomerSession $customerSession,
        private readonly RedirectFactory $redirectFactory,
        private readonly ManagerInterface $messageManager
    ) {
    }

    public function execute()
    {
        $redirect = $this->redirectFactory->create();
        $redirect->setHeader('Cache-Control', 'no-store', true);
        $redirect->setHeader('Referrer-Policy', 'no-referrer', true);

        $token = (string)$this->request->getParam('t', '');
        $customerId = $this->tokenService->consume($token);

        if ($customerId === null || $customerId <= 0) {
            $this->messageManager->addErrorMessage(
                __('Link logowania jest nieprawidłowy lub wygasł. Wygeneruj nowy kod na PC.')
            );
            return $redirect->setPath('customer/account/login');
        }

        if (!$this->customerSession->loginById($customerId)) {
            $this->messageManager->addErrorMessage(
                __('Nie udało się utworzyć sesji sklepu. Spróbuj ponownie.')
            );
            return $redirect->setPath('customer/account/login');
        }

        return $redirect->setPath('/');
    }
}
