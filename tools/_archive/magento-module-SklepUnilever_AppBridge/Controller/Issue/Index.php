<?php
declare(strict_types=1);

namespace SklepUnilever\AppBridge\Controller\Issue;

use Magento\Customer\Model\Session as CustomerSession;
use Magento\Framework\App\Action\HttpGetActionInterface;
use Magento\Framework\App\CsrfAwareActionInterface;
use Magento\Framework\App\Request\InvalidRequestException;
use Magento\Framework\App\RequestInterface;
use Magento\Framework\App\Action\HttpPostActionInterface;
use Magento\Framework\Controller\Result\JsonFactory;
use Magento\Store\Model\StoreManagerInterface;
use SklepUnilever\AppBridge\Model\TokenService;

/**
 * Mint jednorazowego URL logowania PC.
 * Wymaga zalogowanego customera (sesja Magento z WebView telefonu).
 *
 * GET|POST /sklepunilever-bridge/issue?pcSessionId=...
 */
class Index implements HttpGetActionInterface, HttpPostActionInterface, CsrfAwareActionInterface
{
    public function __construct(
        private readonly RequestInterface $request,
        private readonly CustomerSession $customerSession,
        private readonly TokenService $tokenService,
        private readonly JsonFactory $jsonFactory,
        private readonly StoreManagerInterface $storeManager
    ) {
    }

    public function createCsrfValidationException(RequestInterface $request): ?InvalidRequestException
    {
        return null;
    }

    public function validateForCsrf(RequestInterface $request): ?bool
    {
        return true;
    }

    public function execute()
    {
        $result = $this->jsonFactory->create();
        $result->setHeader('Cache-Control', 'no-store', true);

        if (!$this->customerSession->isLoggedIn()) {
            return $result->setHttpResponseCode(401)->setData([
                'ok' => false,
                'error' => 'not_logged_in',
            ]);
        }

        $customerId = (int)$this->customerSession->getCustomerId();
        $pcSessionId = (string)$this->request->getParam('pcSessionId', '');

        try {
            $issued = $this->tokenService->issue(
                $customerId,
                $pcSessionId !== '' ? $pcSessionId : null
            );
        } catch (\Throwable $e) {
            return $result->setHttpResponseCode(500)->setData([
                'ok' => false,
                'error' => 'issue_failed',
            ]);
        }

        $base = rtrim($this->storeManager->getStore()->getBaseUrl(), '/');
        $ssoUrl = $base . '/sklepunilever-bridge/consume?t=' . rawurlencode($issued['token']);

        return $result->setData([
            'ok' => true,
            'ssoUrl' => $ssoUrl,
            'expiresAt' => $issued['expiresAt'],
            'ttlSec' => TokenService::TTL_SECONDS,
        ]);
    }
}
